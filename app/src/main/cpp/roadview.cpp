#include "lanes.h"
#include "signs.h"
#include "road_damage.h"
#include "preview.h"
#include "side_view.h"
#include <android/native_window_jni.h>
#include <android/log.h>
#include <jni.h>
#include <atomic>
#include <cstdlib>
#include <cstring>
#include <chrono>
#include <condition_variable>
#include <memory>
#include <mutex>
#include <thread>
#include <future>
#include <sys/resource.h>

extern "C" JNIEXPORT jint JNICALL JNI_OnLoad(JavaVM*, void*) {
    // Let Android schedule cores. Virtual machines may expose an incomplete
    // CPU topology to the bundled OpenMP runtime.
    setenv("KMP_AFFINITY","disabled",1);
    setenv("OMP_WAIT_POLICY","PASSIVE",1);
    return JNI_VERSION_1_6;
}

namespace {
using namespace rv;
using Clock=std::chrono::steady_clock;
void error(const char* msg) { __android_log_print(ANDROID_LOG_ERROR,"RoadView","%s",msg); }

bool gpuAvailable(){
#if defined(__aarch64__) || defined(ROADVIEW_EMULATOR_GPU)
    static std::once_flag once;
    std::call_once(once,[]{ncnn::create_gpu_instance();});
    return ncnn::get_gpu_count()>0;
#else
    return false;
#endif
}

// The camera owns its image until this call returns. Only owned OpenCV storage
// crosses over to the inference thread.
struct Plane {
    unsigned char* bytes;
    int stride, step;
    Plane(JNIEnv* env,jobject plane,int row,int pixel,int x,int y,int w,int h)
            : stride(row), step(pixel) {
        auto* p=static_cast<unsigned char*>(env->GetDirectBufferAddress(plane));
        const auto size=env->GetDirectBufferCapacity(plane);
        const int64_t start=int64_t(y)*row+int64_t(x)*pixel;
        const int64_t end=start+int64_t(h-1)*row+int64_t(w-1)*pixel+1;
        if(!p || start<0 || pixel<1 || pixel>4 || row<(int64_t(x)+w-1)*pixel+1 || end>size || end<=start)
            throw std::runtime_error("Invalid YUV plane");
        bytes=p+start;
    }
    void pack(unsigned char* out,int w,int h) const {
        for(int row=0;row<h;++row) {
            const auto* line=bytes+size_t(row)*stride;
            if(step==1)std::memcpy(out,line,w);
            else for(int i=0;i<w;++i)out[i]=line[step*i];
            out+=w;
        }
    }
};
struct Job {
    Batch capture;
    cv::Mat pixels;
    int epoch=0;
    bool wideSide=false;
};
struct Result {
    Batch batch;
    int epoch=0;
    float ms=0;
};
// Keep one inference thread for the lifetime of this application process.
// Model changes release all networks and images. The parked executor remains
// available to prevent nested OpenMP runtimes reinitializing on a new thread.
class Executor {
    std::mutex mutex;
    std::condition_variable signal;
    std::deque<std::packaged_task<void()>> tasks;
    bool stop=false;
    std::thread runner;
    Executor() : runner([this]{
        setpriority(PRIO_PROCESS,0,0);
        while(true) {
            std::packaged_task<void()> next;
            {
                std::unique_lock<std::mutex> lock(mutex);
                signal.wait(lock,[&]{return stop || !tasks.empty();});
                if(stop && tasks.empty())return;
                next=std::move(tasks.front());
                tasks.pop_front();
            }
            next();
        }
    }) {}
public:
    static Executor& instance(){ static Executor queue;return queue; }
    static Executor& auxiliary(){static Executor queue;return queue;}
    static Executor& surface(){static Executor queue;return queue;}
    std::future<void> run(std::packaged_task<void()> task) {
        auto done=task.get_future();
        {std::lock_guard<std::mutex> lock(mutex);tasks.push_back(std::move(task));}
        signal.notify_one();
        return done;
    }
    ~Executor(){
        {std::lock_guard<std::mutex> lock(mutex);stop=true;}
        signal.notify_one();runner.join();
    }
};
class SignWorker {
public:
    struct Job {cv::Mat rgba;vector<Detection> vehicles;cv::Size bounds;int epoch;int64_t time;};
    struct Result {vector<Sign> signs;int epoch;int64_t time;};
private:
    std::mutex guard;std::condition_variable signal;
    std::unique_ptr<Job> queued;std::unique_ptr<Result> completed;
    bool quit=false,busy=false;
    int64_t last=-10000;
    std::future<void> done;
    std::atomic<int> state{0};
    void work(const std::string& path,bool gpu){
        setpriority(PRIO_PROCESS,0,8);
        try {
            gpu=gpu && gpuAvailable();
            std::unique_ptr<SignModel> model;
            try {model=std::make_unique<SignModel>(path,gpu);}
            catch(...) {gpu=false;model=std::make_unique<SignModel>(path,false);}
            state=1;
            while(true){
                std::unique_ptr<Job> job;
                {
                    std::unique_lock<std::mutex> lock(guard);
                    signal.wait(lock,[&]{return queued || quit;});
                    if(quit)return;
                    job=std::move(queued);
                }
                vector<Sign> detections;
                try{detections=model->detect(job->rgba,job->vehicles,job->bounds);}
                catch(...){
                    if(!gpu)throw;
                    gpu=false;model=std::make_unique<SignModel>(path,false);
                    detections=model->detect(job->rgba,job->vehicles,job->bounds);
                }
                auto result=std::make_unique<Result>(Result{std::move(detections),job->epoch,job->time});
                std::lock_guard<std::mutex> lock(guard);
                completed=std::move(result);busy=false;
            }
        }catch(const std::exception& e){error(e.what());state=-1;}
        catch(...){error("Traffic sign inference unavailable");state=-1;}
    }
public:
    SignWorker(std::string path,bool gpu){
        done=Executor::auxiliary().run(std::packaged_task<void()>([this,path=std::move(path),gpu]{work(path,gpu);}));
    }
    ~SignWorker(){
        {std::lock_guard<std::mutex> lock(guard);quit=true;queued.reset();}
        signal.notify_one();if(done.valid())done.wait();
    }
    void submit(const cv::Mat& rgba,const vector<Track>& tracks,cv::Size bounds,int epoch,int64_t time){
        std::lock_guard<std::mutex> lock(guard);
        if(quit || busy || completed || state.load()<0 || (time>=last && time-last<160))return;
        vector<Detection> vehicles;
        for(auto& t:tracks)if(t.visible)vehicles.push_back({t.box,t.score,t.label});
        queued=std::make_unique<Job>(Job{rgba,std::move(vehicles),bounds,epoch,time});
        busy=true;last=time;signal.notify_one();
    }
    std::unique_ptr<Result> take(){
        std::lock_guard<std::mutex> lock(guard);return std::move(completed);
    }
    int status()const{return state.load();}
};

class RoadDamageWorker {
public:
    struct Job {cv::Mat rgba,gray;vector<Detection> vehicles;int epoch;int64_t time;float horizon;};
    struct Result {vector<RoadDamage> objects;cv::Mat gray;int epoch;int64_t time;};
private:
    std::mutex guard;std::condition_variable signal;
    std::unique_ptr<Job> queued;std::unique_ptr<Result> completed;
    bool quit=false,busy=false;int64_t last=-10000;std::atomic<int> state{0};std::future<void> done;
    void work(const std::string& path,bool gpu){
        // Road hazards are brief; do not starve this worker behind both other networks.
        setpriority(PRIO_PROCESS,0,4);
        try{
            gpu=gpu && gpuAvailable();std::unique_ptr<RoadDamageModel> model;
            try{model=std::make_unique<RoadDamageModel>(path,gpu);}
            catch(...){gpu=false;model=std::make_unique<RoadDamageModel>(path,false);}
            state=1;
            while(true){
                std::unique_ptr<Job> job;
                {std::unique_lock<std::mutex> lock(guard);signal.wait(lock,[&]{return queued || quit;});if(quit)return;job=std::move(queued);}
                vector<RoadDamage> detections;
                try{detections=model->detect(job->rgba,job->vehicles,job->gray.size(),job->horizon);}
                catch(...){if(!gpu)throw;gpu=false;model=std::make_unique<RoadDamageModel>(path,false);detections=model->detect(job->rgba,job->vehicles,job->gray.size(),job->horizon);}
                auto result=std::make_unique<Result>(Result{std::move(detections),job->gray,job->epoch,job->time});
                std::lock_guard<std::mutex> lock(guard);completed=std::move(result);busy=false;
            }
        }catch(const std::exception& e){error(e.what());state=-1;}
        catch(...){error("Road surface inference unavailable");state=-1;}
    }
public:
    RoadDamageWorker(std::string path,bool gpu){done=Executor::surface().run(std::packaged_task<void()>([this,path=std::move(path),gpu]{work(path,gpu);}));}
    ~RoadDamageWorker(){ {std::lock_guard<std::mutex> lock(guard);quit=true;queued.reset();}signal.notify_one();if(done.valid())done.wait();}
    void submit(const cv::Mat& rgba,const cv::Mat& gray,const vector<Track>& tracks,int epoch,int64_t time,float horizon){
        std::lock_guard<std::mutex> lock(guard);
        if(quit || busy || completed || state.load()<0 || (time>=last && time-last<120))return;
        vector<Detection> vehicles;for(auto& t:tracks)if(t.visible)vehicles.push_back({t.box,t.score,t.label});
        queued=std::make_unique<Job>(Job{rgba,gray.clone(),std::move(vehicles),epoch,time,horizon});busy=true;last=time;signal.notify_one();
    }
    std::unique_ptr<Result> take(){std::lock_guard<std::mutex> lock(guard);return std::move(completed);}
    int status()const{return state.load();}
};

class Engine {
    Tracker tracker;
    Lanes lanes;
    SignTimeline signTimeline;
    RoadProgress roadProgress;
    CrossingPass crossing;
    std::unique_ptr<SignWorker> signs;
    std::unique_ptr<RoadDamageWorker> damageWorker;
    RoadDamageDisplay damageDisplay;
    std::string modelPath;
    bool wantSignGpu;
    std::mutex guard;
    std::condition_variable signal;
    std::unique_ptr<Job> queued;
    std::unique_ptr<Result> completed;
    bool quit=false,busy=false;
    int epoch=0;
    std::atomic<int> backend{0};
    float lastMs=0, age=0;
    int count=0;
    std::future<void> done;
    void work(std::string path,int profile,bool wantGpu) {
        bool gpu=false;
        SideView side;
        try {
#if defined(__aarch64__) || defined(ROADVIEW_EMULATOR_GPU)
            if(wantGpu) {
                gpu=gpuAvailable();
            }
#endif
            std::unique_ptr<Detector> detector;
            try { detector=std::make_unique<Detector>(profile,gpu,path); }
            catch(const std::exception& e) {
                if(!gpu)throw;
                error(e.what());
                gpu=false;
                detector=std::make_unique<Detector>(profile,false,path);
            }
            while(true) {
                std::unique_ptr<Job> job;
                {
                    std::unique_lock<std::mutex> lock(guard);
                    signal.wait(lock,[&]{return queued || quit;});
                    if(quit)return;
                    job=std::move(queued);
                }
                auto result=std::make_unique<Result>();
                result->batch=std::move(job->capture);
                result->epoch=job->epoch;
                auto started=Clock::now();
                auto detect=[&]{
                    auto& batch=result->batch;
                    batch.objects=detector->detect(job->pixels,batch.gray.size());
                    if(job->wideSide)
                        side.supplement(*detector,job->pixels,batch.gray.size(),batch.time,batch.objects);
                };
                try {detect();}
                catch(const std::exception& e) {
                    if(!gpu)throw;
                    error(e.what());
                    gpu=false;
                    detector=std::make_unique<Detector>(profile,false,path);
                    detect();
                }
                result->ms=std::chrono::duration<float,std::milli>(Clock::now()-started).count();
                backend=gpu ? 2:1;
                std::lock_guard<std::mutex> lock(guard);
                completed=std::move(result);
                busy=false;
            }
        } catch(const std::exception& e) {
            error(e.what());backend=-1;
        } catch(...) { error("Inference failed");backend=-1; }
    }
public:
    Engine(std::string dir,int profile,bool gpu) : modelPath(dir),wantSignGpu(gpu) {
        static std::once_flag once;
        std::call_once(once,[]{cv::setNumThreads(1);});
        done=Executor::instance().run(std::packaged_task<void()>([this,dir=std::move(dir),profile,gpu]{
            work(dir,profile,gpu);
        }));
    }
    ~Engine() {
        {std::lock_guard<std::mutex> lock(guard);quit=true;queued.reset();}
        signal.notify_one();
        if(done.valid())done.wait();
    }
    cv::Mat lastClean;
    int64_t lastPts=0;
    CameraHealth health;
    void reset() { health={};lastClean.release();++epoch;tracker.reset();lanes.reset();signTimeline.reset();roadProgress.reset();crossing.reset();damageDisplay.reset();age=0; }
    void configureSigns(int mask,const int* seconds,int count){signTimeline.configure(mask,seconds,count);}
    void process(cv::Mat& rgba,const cv::Mat& gray,int64_t time,ANativeWindow* window,float* stats,int flags,float referenceX,float horizon,float viewport,bool wideSide) {
        std::unique_ptr<Result> ready;
        {
            std::lock_guard<std::mutex> lock(guard);
            ready=std::move(completed);
        }
        if(ready && ready->epoch!=epoch)ready.reset();
        const auto flowStart=Clock::now();
        bool cut=tracker.advance(gray,time,ready?&ready->batch:nullptr);
        if(cut){++epoch;signTimeline.reset();roadProgress.reset();crossing.reset();damageDisplay.reset();}
        if(ready) {lastMs=ready->ms;age=float(time-ready->batch.time);++count;}
        stats[5]=std::chrono::duration<float,std::milli>(Clock::now()-flowStart).count();
        {
            std::lock_guard<std::mutex> lock(guard);
            // A result arriving during tracking must be consumed before the next
            // snapshot, so association always uses the correct exposure.
            if(!busy && !completed && backend.load()>=0) {
                busy=true;
                queued=std::make_unique<Job>(Job{tracker.snapshot(),rgba,epoch,wideSide && (flags&1)});
                signal.notify_one();
            }
        }
        bool showSigns=flags&131072;
        if(showSigns && !signs && backend.load()>0)signs=std::make_unique<SignWorker>(modelPath,wantSignGpu);
        if(signs){
            auto found=signs->take();
            if(showSigns && found && found->epoch==epoch && time>=found->time && time-found->time<1800)
                signTimeline.observe(found->signs,found->time);
            if(showSigns)signs->submit(rgba,tracker.tracks(),gray.size(),epoch,time);
            stats[7]=float(signs->status());
        }
        if(!showSigns){signTimeline.reset();roadProgress.reset();crossing.reset();}
        bool showDamage=flags&262144;
        if(showDamage && !damageWorker && backend.load()>0)damageWorker=std::make_unique<RoadDamageWorker>(modelPath,wantSignGpu);
        if(showDamage)damageDisplay.advance(gray,time);else damageDisplay.reset();
        if(damageWorker){
            auto found=damageWorker->take();
#ifdef ROADVIEW_EMULATOR_GPU
            if(found && !found->objects.empty())__android_log_print(ANDROID_LOG_INFO,"RoadViewDamage","source=%lld current=%lld count=%zu epoch=%d/%d",(long long)found->time,(long long)time,found->objects.size(),found->epoch,epoch);
#endif
            if(showDamage && found && found->epoch==epoch)damageDisplay.observe(found->objects,found->gray,gray,found->time,time);
            if(showDamage)damageWorker->submit(rgba,gray,tracker.tracks(),epoch,time,horizon);
            stats[8]=float(damageWorker->status());
        }
        stats[0]=float(backend.load());
        stats[1]=lastMs;
        stats[2]=float(count);
        stats[3]=age;
        stats[4]=0;
        for(const auto& t:tracker.tracks())if(t.visible)stats[4]++;
        if(ANativeWindow_getWidth(window)!=rgba.cols || ANativeWindow_getHeight(window)!=rgba.rows ||
           ANativeWindow_getFormat(window)!=WINDOW_FORMAT_RGBA_8888) {
            if(ANativeWindow_setBuffersGeometry(window,rgba.cols,rgba.rows,WINDOW_FORMAT_RGBA_8888))return;
        }
        ANativeWindow_Buffer buf{};
        if(ANativeWindow_lock(window,&buf,nullptr)!=0)return;
        try {
            if(buf.width==rgba.cols && buf.height==rgba.rows && buf.format==WINDOW_FORMAT_RGBA_8888) {
                cv::Mat view(buf.height,buf.width,CV_8UC4,buf.bits,buf.stride*4);
                rgba.copyTo(view);
                if(cut || !(flags&(32|2048)))lanes.reset();
                if(flags&(32|2048))lanes.draw(view,gray,tracker.tracks(),time,flags&32,flags&4096,flags&65536,referenceX,horizon,flags);
                paint(view,gray.size(),tracker.tracks(),flags,lanes.target());
                if(showDamage)stats[9]=float(damageDisplay.draw(view,gray.size(),flags,tracker.tracks()));
                if(showSigns){
                    float progress=roadProgress.advance(gray,tracker.tracks(),time,horizon);
                    if(crossing.update(gray,rgba,time))signTimeline.passedCrossing(time);
                    signTimeline.leftMarking(lanes.knownBoundary(0),lanes.physicalEdge(0),lanes.stableStyle(0),
                                             lanes.anotherLaneAcrossLeft(gray.rows,time),time);
                    signTimeline.advance(time,progress,lanes.paired(),lanes.bendEvidence(gray.rows));
                    cv::Mat visible=view(visiblePreview(view.size(),viewport));
                    SignIcons::paint(visible,signTimeline.visible(time));
                }
                stats[6]=1.f;
            }
        } catch(...) {ANativeWindow_unlockAndPost(window);throw;}
        if(ANativeWindow_unlockAndPost(window)!=0)stats[6]=0;
        if(stats[6]>0){
            // Only a posted buffer advances the player and the editor snapshot.
            lastClean=rgba;lastPts=time;
            stats[10]=float(rgba.cols)/rgba.rows;
        }
    }
};
}
extern "C" JNIEXPORT jlong JNICALL
Java_com_interfaz_roadview_Engine_open(JNIEnv* env,jclass,jstring directory,jint profile,jboolean gpu) {
    const char* dir=env->GetStringUTFChars(directory,nullptr);
    if(!dir)return 0;
    std::unique_ptr<Engine> instance;
    try { instance=std::make_unique<Engine>(dir,profile,gpu); }
    catch(const std::exception& e) { error(e.what()); }
    env->ReleaseStringUTFChars(directory,dir);
    return reinterpret_cast<jlong>(instance.release());
}
extern "C" JNIEXPORT void JNICALL
Java_com_interfaz_roadview_Engine_close(JNIEnv*,jclass,jlong ptr) { delete reinterpret_cast<Engine*>(ptr); }
extern "C" JNIEXPORT void JNICALL
Java_com_interfaz_roadview_Engine_clear(JNIEnv*,jclass,jlong ptr) { if(ptr)reinterpret_cast<Engine*>(ptr)->reset(); }
extern "C" JNIEXPORT void JNICALL
Java_com_interfaz_roadview_Engine_configureSigns(JNIEnv* env,jclass,jlong ptr,jint mask,jintArray durations){
    if(!ptr || !durations || env->GetArrayLength(durations)!=16)return;
    jint seconds[16];env->GetIntArrayRegion(durations,0,16,seconds);
    if(!env->ExceptionCheck())reinterpret_cast<Engine*>(ptr)->configureSigns(mask,seconds,16);
}
extern "C" JNIEXPORT jint JNICALL
Java_com_interfaz_roadview_Engine_draw(JNIEnv* env,jclass,jlong ptr,jobject surface,
        jobject y,jobject u,jobject v,jint sy,jint su,jint sv,jint pu,jint pv,
        jint left,jint top,jint w,jint h,jint rotate,jlong time,jfloatArray dst,jint flags,jfloat referenceX,jfloat horizon,
        jfloat viewport,jboolean checkCamera,jboolean wideSide) {
    if(!ptr || !surface || w<16 || h<16 || w>8192 || h>8192 ||
            (left|top|w|h)&1 || left<0 || top<0 || env->GetArrayLength(dst)<11 || !y || (!u!=!v))return -1;
    std::unique_ptr<ANativeWindow,decltype(&ANativeWindow_release)> win(
        ANativeWindow_fromSurface(env,surface),ANativeWindow_release);
    if(!win)return 0;
    try {
        auto* engine=reinterpret_cast<Engine*>(ptr);
        cv::Mat raw,rgba;
        if(!u){
            auto* p=env->GetDirectBufferAddress(y);
            if(!p || sy!=w*4 || env->GetDirectBufferCapacity(y)<int64_t(sy)*h)return -1;
            // Inference and snapshots outlive the camera's reusable readback buffer.
            rgba=cv::Mat(h,w,CV_8UC4,p,sy).clone();
        } else {
            const Plane py(env,y,sy,1,left,top,w,h);
            const Plane cb(env,u,su,pu,left/2,top/2,w/2,h/2);
            const Plane cr(env,v,sv,pv,left/2,top/2,w/2,h/2);
            raw=cv::Mat(h,w,CV_8UC1,py.bytes,sy);
            const auto a=reinterpret_cast<uintptr_t>(cb.bytes), b=reinterpret_cast<uintptr_t>(cr.bytes);
            if(pu==2 && pv==2 && su==sv && su>=w+left && (a+1==b || b+1==a)) {
                cv::Mat chroma(h/2,w/2,CV_8UC2,a<b?cb.bytes:cr.bytes,su);
                cv::cvtColorTwoPlane(raw,chroma,rgba,a<b?cv::COLOR_YUV2RGBA_NV12:cv::COLOR_YUV2RGBA_NV21);
            } else {
                cv::Mat packed(h*3/2,w,CV_8UC1);
                py.pack(packed.data,w,h);
                cb.pack(packed.data+w*h,w/2,h/2);
                cr.pack(packed.data+w*h+w*h/4,w/2,h/2);
                cv::cvtColor(packed,rgba,cv::COLOR_YUV2RGBA_I420);
            }
        }
        if(checkCamera){
            int state=engine->health.inspect(rgba);
            if(state<0)return state;
        }
        if(raw.empty() || rgba.cols!=w || rgba.rows!=h){
            raw.release();
            cv::cvtColor(rgba,raw,cv::COLOR_RGBA2GRAY);
        }
        w=rgba.cols;h=rgba.rows;
        const double base=std::min(1.,640./std::max(w,h));
        cv::Mat gray;
        cv::resize(raw,gray,{},base,base,cv::INTER_LINEAR);
        if(std::max(w,h)>1280) {
            const double scale=1280./std::max(w,h);
            cv::resize(rgba,rgba,{},scale,scale,cv::INTER_LINEAR);
        }
        if(rotate) {
            int dir=rotate==90?cv::ROTATE_90_CLOCKWISE:rotate==180?cv::ROTATE_180:cv::ROTATE_90_COUNTERCLOCKWISE;
            cv::rotate(gray,gray,dir);
            cv::rotate(rgba,rgba,dir);
        }
        float metrics[11]{};
        engine->process(rgba,gray,time,win.get(),metrics,flags,referenceX,horizon,viewport,checkCamera && wideSide);
        env->SetFloatArrayRegion(dst,0,11,metrics);
        return int(metrics[6]);
    } catch(const std::exception& e){error(e.what());return -2;}
      catch(...){error("Frame conversion failed");return -2;}
}

extern "C" JNIEXPORT jintArray JNICALL
Java_com_interfaz_roadview_Engine_capture(JNIEnv* env,jclass,jlong ptr) {
    auto* instance=reinterpret_cast<Engine*>(ptr);
    if(!instance || instance->lastClean.empty())return nullptr;
    try {
        cv::Mat bgra;
        cv::cvtColor(instance->lastClean,bgra,cv::COLOR_RGBA2BGRA);
        const int count=int(bgra.total());
        auto out=env->NewIntArray(count+4);
        if(!out)return nullptr;
        jint meta[4]={bgra.cols,bgra.rows,jint(instance->lastPts),jint(instance->lastPts>>32)};
        env->SetIntArrayRegion(out,0,4,meta);
        env->SetIntArrayRegion(out,4,count,reinterpret_cast<const jint*>(bgra.data));
        return out;
    } catch(const std::exception& e){error(e.what());return nullptr;}
}
