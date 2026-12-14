#pragma once
#include "detector.h"
#include "lateral.h"
#include <opencv2/video/tracking.hpp>
#include <cstdint>
#include <deque>
#include <numeric>

namespace rv {
inline Point center(const Rect& r) { return (r.tl()+r.br())*.5f; }
inline float length(const Point& p) { return std::sqrt(p.dot(p)); }
inline float median(vector<float>& v) {
    if(v.empty()) return 0;
    const auto mid=v.begin()+v.size()/2;
    std::nth_element(v.begin(),mid,v.end());
    return *mid;
}
struct Track {
    Rect box;
    int id=0, label=0, hits=0, missed=0, weak=0;
    int nextLabel=-1,classVotes=0;
    // +1 same direction, -1 oncoming, 0 insufficient evidence.
    int direction=0,observations=0;
    float facing=0,motion=0;
    int rearViews=0,frontHold=0,closing=0,sideSweep=0;
    Lateral lateral;
    Roadside shoulder;
    bool stationary()const{return shoulder.still && !person() && !bike() && lateral.kind!=Lateral::Crossing;}
    bool nonLongitudinal()const{return stationary() || lateral.kind!=Lateral::None;}
    int directionMask() const {
        if(stationary())return 16384;
        if(lateral.kind!=Lateral::None)return lateral.mask();
        return direction==1?256:direction==-1?512:1024;
    }
    Point contact() const {return Point(box.x+.5f*box.width,box.br().y);}
    void observeView(float front){
        auto before=lateral.kind;
        lateral.aspect(box.width/std::max(1.f,box.height), !person() && !bike(),label==5 || label==7);
        if(person() || lateral.kind!=Lateral::None || before!=Lateral::None){
            direction=0;motion=facing=0;observations=rearViews=frontHold=closing=0;
            if(person() || lateral.kind!=Lateral::None)return;
        }
        if(front>=.73f){frontHold=3;rearViews=0;}
        else if(front<.38f){rearViews=std::min(6,rearViews+1);if(frontHold)--frontHold;}
        else if(front>.60f)rearViews=std::max(0,rearViews-1);
        if(std::abs(front-.5f)<.12f)return;
        ++observations;
        facing=std::clamp(facing+(.5f-front)*4.f,-5.f,5.f);
    }
    void decide(){
        if(person() || nonLongitudinal() || std::abs(sideSweep)>=2){direction=0;return;}
        // Relative expansion alone cannot distinguish an overtaken vehicle
        // from an oncoming one. Reject conflicting oblique views.
        if(!bike() && box.width>box.height*2.21f && std::abs(facing)<2.f){direction=0;return;}
        if(std::abs(facing)>=1.3f && facing*motion<0 && std::abs(facing)<2.6f && std::abs(motion)>1.6f){
            direction=0;return;
        }
        float score=facing+motion;
        // Scale and road flow can agree for several frames on a front view.
        // Require independent rear aspect evidence before admitting cars.
        bool rear=bike()?motion>=2:(rearViews>=2 && facing>=1.15f && !frontHold &&
                                  closing<3 && motion> -2.25f);
        if(score>=2.f && rear)direction=1;
        else if(score<=-2.0f && (observations>=2 || motion<=-2))direction=-1;
        else if((direction==1 && !rear) || direction*score<.25f)direction=0;
    }
    bool bike() const {return label==1 || label==3;}
    int64_t seen=0, measured=0;
    int latency=0;
    float score=0;
    bool visible=false, leaving=false;
    vector<Point> features;
    Point lastDelta;
    bool person() const {return label==0;}
};
struct Batch {
    cv::Mat gray;
    int64_t time=0;
    vector<Detection> objects;
    vector<Track> atCapture;
};

// All coordinates are in the downscaled luminance plane.
class Flow {
    static void seed(const cv::Mat& gray,Track& track) {
        track.features.clear();
        Rect b=track.box;
        const float inset=track.person()?.07f:.10f;
        const cv::Rect roi=Rect(b.x+b.width*inset,b.y+b.height*inset,
                             b.width*(1-2*inset),b.height*(1-2*inset)) & Rect(0,0,gray.cols,gray.rows);
        if(roi.width<3 || roi.height<4) return;
        const int count=b.area()>2600 ? 24:14;
        const float spacing=std::max(2.5f,std::min(15.f,std::min(b.width,b.height)/5.f));
        cv::goodFeaturesToTrack(gray(roi),track.features,count,.012,spacing);
        for(auto& point:track.features) point+=Point(roi.x,roi.y);
    }

    // Small, distant cars may have fewer than three independent LK features.
    // Verify appearance in both directions instead of freezing or averaging boxes.
    static bool patchShift(const cv::Mat& prev,const cv::Mat& now,Track& t,Rect prior) {
        if(!t.visible || t.hits<2 || t.missed>1 || prior.width>54 || prior.height>48 ||
           prior.width<10 || prior.height<9 || t.person())return false;
        cv::Rect ref=prior;
        const cv::Rect bounds(0,0,prev.cols,prev.rows);
        if((ref&bounds)!=ref || ref.x<6 || ref.br().x>prev.cols-6)return false;
        cv::Scalar mean,stddev;cv::meanStdDev(prev(ref),mean,stddev);
        if(stddev[0]<9)return false;
        auto match=[&](const cv::Mat& a,const cv::Mat& b,cv::Rect r,cv::Point& displacement){
            cv::Rect search=(r+cv::Size(12,12)-cv::Point(6,6))&bounds;
            cv::Mat corr;
            cv::matchTemplate(b(search),a(r),corr,cv::TM_CCOEFF_NORMED);
            double score=0;cv::Point peak;
            cv::minMaxLoc(corr,nullptr,&score,nullptr,&peak);
            displacement=peak+search.tl()-r.tl();
            if(!(score>.86) || std::abs(displacement.x)>=6 || std::abs(displacement.y)>=6)return false;
            cv::rectangle(corr,cv::Rect(peak.x-2,peak.y-2,5,5),cv::Scalar(-1),-1);
            double runnerUp=0;cv::minMaxLoc(corr,nullptr,&runnerUp);
            return score-runnerUp>.035;
        };
        cv::Point f,b;
        if(!match(prev,now,ref,f) || !match(now,prev,ref+f,b) || cv::norm(f+b)>1)return false;
        t.lastDelta=Point(f);t.box=prior+t.lastDelta;t.weak=0;t.features.clear();
        return true;
    }
    static void estimate(Track& tr, vector<Point>& src,vector<Point>& dst) {
        vector<float> dx,dy,ratios;
        const auto n=src.size();
        for(size_t i=0;i<n;++i){
            const Point d=dst[i]-src[i];
            dx.push_back(d.x); dy.push_back(d.y);
        }
        Point shift(median(dx),median(dy));
        const float extent=std::min(tr.box.width,tr.box.height);
        const float gate=std::clamp(1.5f+.05f*extent,1.6f,9.f);
        const float minSpan=std::max(7.f,extent*.32f);
        const Point origin=center(tr.box);
        if(n>=5 && extent>=12){
            for(size_t a=0;a<n;++a) for(size_t b=a+1;b<n;++b){
                const float before=length(src[a]-src[b]);
                if(before>=minSpan) {
                    float ratio=length(dst[a]-dst[b])/before;
                    if(ratio>.72f && ratio<1.38f)ratios.push_back(ratio);
                }
            }
        }
        float scale=ratios.size()>=6?median(ratios):1.f;
        if(std::abs(scale-1)<.0025f) scale=1;
        dx.clear(); dy.clear();
        for(size_t i=0;i<n;++i){
            const Point move=dst[i]-src[i]-(src[i]-origin)*(scale-1);
            dx.push_back(move.x);dy.push_back(move.y);
        }
        shift=Point(median(dx),median(dy));
        vector<Point> keep;
        for(size_t i=0;i<n;++i) {
            if(length(dst[i]-src[i]-shift-(src[i]-origin)*(scale-1))<gate)keep.push_back(dst[i]);
        }
        const size_t required=(extent<14?2:3);
        if(keep.size()>=required && keep.size()*3>=tr.features.size()){
            const Point moved=origin+shift;
            tr.box=Rect(moved.x-tr.box.width*scale*.5f,moved.y-tr.box.height*scale*.5f,
                        tr.box.width*scale,tr.box.height*scale);
            tr.lastDelta=shift;
            tr.weak=0;
            tr.features=std::move(keep);
        } else {
            // One short dropout can reuse a verified displacement once.
            if (tr.weak==0 && length(tr.lastDelta)<extent*.45f) tr.box+=tr.lastDelta;
            ++tr.weak;
            tr.lastDelta={};
            tr.features.clear();
        }
    }
public:
    static void advance(const cv::Mat& previous,const cv::Mat& current,vector<Track>& tracks,bool road=false,int64_t dt=0,int64_t now=0) {
        if(previous.empty() || tracks.empty())return;
        vector<Point> from,to,back;
        vector<size_t> offsets;
        for(auto& t:tracks) {
            if(t.features.size()<7)seed(previous,t);
            offsets.push_back(from.size());
            for(Point p:t.features) {
                from.push_back(p);
                to.push_back(p+t.lastDelta);
            }
        }
        if(from.empty()){
            for(auto& t:tracks)if(!patchShift(previous,current,t,t.box))++t.weak;
            return;
        }
        // Share the tracking pyramids with road probes. Measure the expansion
        // of textured pavement independently of the vehicle detection.
        size_t start=from.size();
        if(road && previous.cols>=160 && previous.rows>=100){
            for(int band:{73,81,89})for(int k=0;k<10;++k){
                int x=previous.cols*(14+8*k)/100,y=previous.rows*band/100;
                int best=16;Point p;
                for(int j=y-5;j<=y+5;j+=2)for(int i=x-9;i<=x+9;i+=2){
                    int dx=std::abs(previous.at<uchar>(j,i+1)-previous.at<uchar>(j,i-1));
                    int dy=std::abs(previous.at<uchar>(j+1,i)-previous.at<uchar>(j-1,i));
                    if(dx+dy>best){best=dx+dy;p=Point(i,j);}
                }
                if(best<=16 || std::any_of(tracks.begin(),tracks.end(),[&](const Track& t){
                    return t.box.contains(p);
                }))continue;
                from.push_back(p);to.push_back(p);
            }
        }
        size_t roadEnd=from.size();
        // Reuse the LK pyramids, adding a small number of road-contact probes
        // only under side views. Never use pixels inside another tracked box.
        vector<std::pair<size_t,size_t>> local(tracks.size());
        if(road && previous.cols>=160 && previous.rows>=100){
            for(size_t k=0;k<tracks.size();++k){
                auto& t=tracks[k];
                if(!t.visible || t.person() || t.bike())continue;
                if(t.lateral.kind==Lateral::None && (t.box.width<21 ||
                    std::abs(t.contact().x/previous.cols-.5f)<.205f))continue;
                auto base=t.contact();float span=std::max(38.f,t.box.width);
                local[k].first=from.size();
                for(int j=-3;j<=3 && from.size()<roadEnd+72;++j){
                    int x=cvRound(base.x+j*.21f*span),y=cvRound(base.y)+12;
                    if(x<16 || x>=previous.cols-16 || y<15 || y>=previous.rows-13)continue;
                    int best=7;Point probe;
                    for(int u=x-6;u<=x+6;u+=2)for(int v=y-3;v<=y+8;v+=2){
                        int gx=std::abs(previous.at<uchar>(v,u-1)-previous.at<uchar>(v,u+1));
                        int gy=std::abs(previous.at<uchar>(v-1,u)-previous.at<uchar>(v+1,u));
                        int merit=std::min(gx,gy)+std::min(8,gx);
                        if(merit>best){best=merit;probe=Point(u,v);}
                    }
                    if(best<=7 || std::any_of(tracks.begin(),tracks.end(),[&](const Track& other){
                        return other.box.contains(probe);
                    }))continue;
                    from.push_back(probe);to.push_back(probe);
                }
                local[k].second=from.size();
            }
        }
        vector<uchar> fwd,rev;
        vector<float> err,errBack;
        const cv::TermCriteria limit(cv::TermCriteria::COUNT|cv::TermCriteria::EPS,12,.03);
        vector<cv::Mat> a,b;
        const cv::Size patch(15,15);
        const int levels=std::min(cv::buildOpticalFlowPyramid(previous,a,patch,3),
                                  cv::buildOpticalFlowPyramid(current,b,patch,3));
        cv::calcOpticalFlowPyrLK(a,b,from,to,fwd,err,patch,levels,limit,cv::OPTFLOW_USE_INITIAL_FLOW);
        back=from;
        cv::calcOpticalFlowPyrLK(b,a,to,back,rev,errBack,patch,std::min(1,levels),limit,cv::OPTFLOW_USE_INITIAL_FLOW);
        vector<float> rates;
        auto probe=[&](size_t i){return fwd[i] && rev[i] && err[i]<27 && length(from[i]-back[i])<1.5f;};
        for(size_t i=start;i<roadEnd;++i)if(probe(i)){
            for(size_t j=i+1;j<roadEnd;++j)if(probe(j)){
                Point gap=from[j]-from[i];
                if(gap.x<current.cols*.19f || std::abs(gap.y)>current.rows*.035f)continue;
                float scale=(to[j].x-to[i].x)/gap.x-1;
                if(scale>-.02f && scale<.22f)rates.push_back(scale);
            }
        }
        const float roadRate=rates.size()>=3?median(rates):-1;
        vector<float> yawSamples;
        if(road && roadRate>=-.005f)for(size_t i=start;i<roadEnd;++i)if(probe(i)){
            float rel=std::clamp((from[i].y/current.rows-.57f)/.24f,.40f,1.6f);
            yawSamples.push_back(to[i].x-from[i].x-roadRate*rel*(from[i].x-.5f*current.cols));
        }
        float yaw=yawSamples.size()>=5?median(yawSamples):0.f;
        for(size_t k=0;k<tracks.size();++k){
            auto& t=tracks[k];
            vector<Point> validA,validB;
            for(size_t i=offsets[k];i<offsets[k]+t.features.size();++i){
                if(!fwd[i] || !rev[i] || err[i]>31 || length(from[i]-back[i])>1.7f)continue;
                if(to[i].x<0 || to[i].y<0 || to[i].x>=current.cols || to[i].y>=current.rows)continue;
                validA.push_back(from[i]);validB.push_back(to[i]);
            }
            const Point prior=t.lastDelta;
            const float width=t.box.width;
            const float margin=std::max(4.f,width*.18f);
            const bool exiting=(t.box.x<margin && prior.x<-width*.13f) ||
                (t.box.br().x>current.cols-margin && prior.x>width*.13f);
            const Rect before=t.box;
            estimate(t,validA,validB);
            if(t.weak)patchShift(previous,current,t,before);
            if(road && !t.weak && !t.person() && !t.bike() && dt>0){
                // A partial side box can be almost square. Large transverse
                // motion invalidates a rear-view prediction even before the
                // whole vehicle is visible. Allow for steering and expansion.
                float growth=t.box.width/std::max(1.f,width)-1.f;
                float lateral=t.lastDelta.x-yaw-(center(before).x-current.cols*.5f)*growth;
                float limit=std::max(2.2f,width*.076f)*std::clamp(dt/33.f,.65f,3.f);
                if(std::abs(lateral)>limit && std::abs(t.lastDelta.x)>.7f*limit){
                    int dir=lateral>0?1:-1;
                    t.sideSweep=dir*std::min(5,std::max(0,dir*t.sideSweep)+1);
                }else if(t.sideSweep)t.sideSweep+=t.sideSweep>0?-1:1;
            }
            if(road && !t.weak && local[k].first && validA.size()>=3){
                vector<float> dx;
                auto base=center(before);
                for(size_t i=local[k].first;i<local[k].second;i++)if(probe(i)){
                    float rel=std::clamp((before.br().y/current.rows-.57f)/.24f,.22f,1.55f);
                    float stretch=std::max(0.f,roadRate)*rel*(base.x-from[i].x);
                    dx.push_back(to[i].x-from[i].x+stretch);
                }
                // A textureless intersection can still have stationary posts
                // or markings elsewhere. Use the wide field only at rest.
                if(dx.size()<3 && std::abs(roadRate)<.005f){
                    dx.clear();
                    for(size_t i=start;i<roadEnd;++i)if(probe(i))dx.push_back(to[i].x-from[i].x);
                    if(dx.size()<6 || std::abs(median(dx))>.60f)dx.clear();
                }
                if(dx.size()>=3){
                    float ref=median(dx);
                    for(float& v:dx)v=std::abs(v-ref);
                    if(median(dx)<std::max(.68f,width*.012f)){
                        t.shoulder.measure(base.x/current.cols,width,t.lastDelta.x,ref,dt,now);
                        float delta=t.lastDelta.x-ref;
                        float raw=t.lastDelta.x-yaw;
                        // Outward motion alone near a frame edge is frequently
                        // parallax from passing a parked car. Require independent
                        // lateral travel instead of labelling every pass CROSSING.
                        bool outward=raw*(base.x-.5f*current.cols)>0;
                        bool rim=std::abs(base.x/current.cols-.5f)>.22f;
                        bool ambiguous=(outward && rim && std::abs(ref)>.7f &&
                                          std::abs(delta)>.45f && std::abs(raw)>1.f);
                        if(!ambiguous && (std::abs(delta)<.55f || delta*raw>0))
                            t.lateral.measure(delta,width,base.x/current.cols,dt,now);
                    }
                }
            }
            if(road && !t.person() && !t.weak && validA.size()>=5 && width>10){
                float growth=t.box.width/width-1.f;
                float nearScale=std::clamp(t.box.height/(current.rows*.24f),.17f,2.f);
                float expected=roadRate*nearScale;
                if((growth>.026f && (roadRate<0 || growth>1.55f*expected+.004f)) ||
                   (roadRate>.004f && growth>.013f && growth>expected*1.7f+.006f))
                    t.closing=std::min(6,t.closing+2);
                else t.closing=std::max(0,t.closing-1);
                float evidence=0;
                if(roadRate>=.005f && expected>.004f){
                    if(growth<expected*.46f)evidence=.36f;
                    else if(growth>expected*1.40f+.004f)evidence=-.62f;
                } else if(roadRate>=0 && growth>.011f)evidence=-.40f;
                if(growth<-.009f)evidence=.5f;
                if(growth>.042f && t.facing<1)evidence=-.85f;
                if(evidence*t.facing<0 && std::abs(t.facing)>2.5f)evidence*=.25f;
                t.motion=std::clamp(t.motion+evidence,-3.f,3.f);
            }
            // Lost features on a fast departure belong to the background now.
            if(exiting && (t.weak>0 || prior.x*t.lastDelta.x < prior.x*prior.x*.22f)) t.leaving=true;
        }
    }
};

// Detections are associated at exposure time. Corrections are then transferred
// along the measured motion, never placed directly on a newer camera frame.
class Tracker {
    cv::Mat last,thumbnail;
    struct Sample {int64_t time;cv::Mat gray;};
    std::deque<Sample> history;
    int64_t lastTime=-1;
    int nextId=1;
    vector<Track> tracks_;
    static void correct(Track& t,const Rect& reference,const Detection& det,int64_t captured) {
        const float sx=t.box.width/reference.width, sy=t.box.height/reference.height;
        const Point shift=center(det.box)-center(reference);
        const Point aligned=center(t.box)+Point(shift.x*sx,shift.y*sy);
        const float w=det.box.width*sx, h=det.box.height*sy;
        const Point live=center(t.box);
        // Keep optical flow within detector localization uncertainty. A real
        // displacement outside that band is applied immediately, without easing.
        auto edge=[](float tracked,float observed,float tolerance) {
            return std::abs(observed-tracked)>tolerance ? observed : tracked;
        };
        const bool reset=t.weak>=2;
        const float cx=edge(live.x,aligned.x,reset?0:std::max(1.25f,w*.043f));
        const float cy=edge(live.y,aligned.y,reset?0:std::max(1.25f,h*.045f));
        const float nw=edge(t.box.width,w,reset?0:std::max(2.f,w*.08f));
        const float nh=edge(t.box.height,h,reset?0:std::max(2.f,h*.08f));
        Rect alignedBox(cx-nw*.5f,cy-nh*.5f,nw,nh);
        if(overlap(t.box,alignedBox)<.82f)t.features.clear();
        t.box=alignedBox;
        t.measured=captured;
        if(det.score>=.23f)t.seen=captured;
        if(det.score>=(t.bike()?.21f:(t.person()?.32f:.26f)) || t.visible)++t.hits;
        t.visible=t.visible || t.hits>=2 || det.score>=.60f;
        t.score=det.score;
        t.observeView(det.front);
        t.missed=0;
        if(det.label==t.label || (det.bike() && t.bike()))t.classVotes=0;
        else if(det.score>=.39f){
            if(t.nextLabel!=det.label){t.nextLabel=det.label;t.classVotes=0;}
            // A rider can first appear as a pedestrian. Keep the rider identity
            // through a short loss of the narrow lower portion of the box.
            const int required=det.bike()?1:(t.bike() && det.person()?4:2);
            if(++t.classVotes>=required){t.label=det.label;t.classVotes=0;}
        }
    }
    void merge(const Batch& batch, const cv::Mat& now, int64_t time) {
        if(batch.time>time || time-batch.time>420)return;
        // Large, partially visible buses are easily confused with shopfronts.
        // Only let confident observations acquire a new track at a clipped edge.
        auto uncertainEdgeBus=[&](const Detection& d){
            return d.label==5 && d.box.height>now.rows*.30f &&
                   (d.box.x<now.cols*.035f || d.box.br().x>now.cols*.965f);
        };
        struct Pair { int track, object; float value; };
        vector<Pair> pairs;
        const auto& refs=batch.atCapture;
        const auto& objects=batch.objects;
        for(int i=0;i<int(refs.size());++i)for(int j=0;j<int(objects.size());++j){
            auto& t=refs[i];auto& o=objects[j];
            const bool riderChange=(t.bike() && o.person()) || (t.person() && o.bike());
            if(!riderChange && (t.person()!=o.person() || t.bike()!=o.bike()))continue;
            const float iou=overlap(t.box,o.box);
            if(riderChange && iou<.40f)continue;
            const float gap=length(center(t.box)-center(o.box))/std::max(6.f,std::min(t.box.width,t.box.height));
            if(iou<.19f && (gap>.40f || iou<.08f))continue;
            pairs.push_back({i,j,iou-(riderChange?.17f:0.f)+.12f*o.score-.08f*gap+(o.score>.28f?.22f:0)});
        }
        std::sort(pairs.begin(),pairs.end(),[](const Pair& a,const Pair& b){return a.value>b.value;});
        vector<bool> assigned(refs.size()),used(objects.size());
        for(const Pair& pair:pairs) {
            if(assigned[pair.track] || used[pair.object])continue;
            const auto& ref=refs[pair.track];
            auto it=std::find_if(tracks_.begin(),tracks_.end(),[&](const Track& t){return t.id==ref.id;});
            // A delayed observation must not resurrect a track that left the view.
            if(it==tracks_.end() || it->leaving){used[pair.object]=true;continue;}
            const Detection& obs=objects[pair.object];
            if(!it->visible && uncertainEdgeBus(obs) && obs.score<.52f){used[pair.object]=true;continue;}
            if(it->weak>=2 && time-batch.time>65) continue;
            const bool checkBus=!it->visible && uncertainEdgeBus(obs) && obs.score<.82f;
            correct(*it,ref.box,obs,batch.time);
            it->latency=int(time-batch.time);
            if(checkBus && it->hits<3)it->visible=false;
            assigned[pair.track]=true;
            used[pair.object]=true;
        }
        for(auto& t:tracks_)if(t.measured<batch.time)++t.missed;
        vector<Track> fresh;
        for(int j=0;j<int(objects.size());++j) {
            const auto& d=objects[j];
            if(used[j] || d.score<(d.bike()?.235f:(d.person()?.35f:.32f)))continue;
            if(uncertainEdgeBus(d) && d.score<.52f)continue;
            Track t;
            t.box=d.box; t.label=d.label; t.score=d.score;
            t.seen=t.measured=batch.time;t.latency=int(time-batch.time);
            t.observeView(d.front);
            t.hits=1;
            t.visible=d.score>=(uncertainEdgeBus(d)?.82f:.60f);
            fresh.push_back(t);
        }
        // Walk delayed new observations through recent frames. A single large
        // jump may otherwise attach a passing car to the building behind it.
        if(!fresh.empty() && time>batch.time){
            cv::Mat previous=batch.gray;int64_t cursor=batch.time;
            if(time-cursor>=100)for(const auto& frame:history){
                if(frame.time-cursor<43 || time-frame.time<23)continue;
                Flow::advance(previous,frame.gray,fresh);
                fresh.erase(std::remove_if(fresh.begin(),fresh.end(),[](const Track& tr){
                    return tr.leaving || tr.weak>=2;
                }),fresh.end());
                if(fresh.empty())break;
                previous=frame.gray;cursor=frame.time;
            }
            if(!fresh.empty())Flow::advance(previous,now,fresh);
        }
        for(auto& t:fresh) {
            if(t.leaving)continue;
            if(t.weak && (time-batch.time>145 || t.box.x<5 || t.box.br().x>now.cols-5))continue;
            auto dup=std::find_if(tracks_.begin(),tracks_.end(),[&](const Track& live){
                return ((live.person()==t.person() && live.bike()==t.bike()) ||
                      (live.bike() && t.person()) || (live.person() && t.bike())) && overlap(live.box,t.box)>.48f;
            });
            if(dup!=tracks_.end()){
                if(dup->measured!=batch.time){
                    const Detection d{t.box,t.score,t.label,std::clamp(.5f-t.facing*.25f,0.f,1.f)};
                    correct(*dup,dup->box,d,batch.time);dup->latency=t.latency;
                }
                continue;
            }
            if(tracks_.size()>=32)break;
            t.id=nextId++;
            tracks_.push_back(std::move(t));
        }
    }
public:
    const vector<Track>& tracks() const { return tracks_; }
    Batch snapshot() const {
        Batch data;
        data.time=lastTime; data.gray=last;
        data.atCapture=tracks_;
        for(auto& t:data.atCapture)t.features.clear();
        return data;
    }
    void reset() { last.release();thumbnail.release();tracks_.clear();history.clear();lastTime=-1; }
    bool advance(const cv::Mat& gray,int64_t time,const Batch* result) {
        cv::Mat small;
        cv::resize(gray,small,cv::Size(48,27),0,0,cv::INTER_AREA);
        bool cut=lastTime>=0 && (time<=lastTime || time-lastTime>220 || last.size()!=gray.size() ||
             cv::norm(small,thumbnail,cv::NORM_L1)/small.total()>48);
        if(cut)reset();
        thumbnail=small;
        Flow::advance(last,gray,tracks_,true,time-lastTime,time);
        if(result && !cut && result->gray.size()==gray.size())merge(*result,gray,time);
        const Rect view(0,0,gray.cols,gray.rows);
        tracks_.erase(std::remove_if(tracks_.begin(),tracks_.end(),[&](const Track& t) {
            const auto age=time-t.seen;
            const float remain=(t.box&view).area()/std::max(1.f,t.box.area());
            const bool edge=t.box.x<4 || t.box.br().x>gray.cols-4;
            // Bridge two missing detector runs only when optical flow still
            // provides a strong current measurement away from the edges.
            const bool strong=!edge && t.hits>=3 && t.weak==0 && t.features.size()>=7 && t.missed<=2;
            const int maxAge=strong?680:(!edge && t.weak==0 && t.missed<=1?std::clamp(t.latency*2+100,480,760):480);
            return t.leaving || (edge && (t.weak>=2 || (t.missed>0 && age>210))) || age>maxAge || (age>300 && t.missed>=3) || (!t.visible && t.missed>=2)
                || (t.weak>=3 && time-t.measured>145) || remain<.18f || t.box.area()<14;
        }),tracks_.end());
        // Remove a stale duplicate only if a stronger measurement is present.
        // Neighbouring vehicles with distinct detections keep their own IDs.
        for(auto& t:tracks_)if(t.visible && (t.missed || t.score<.25f)){
            for(const auto& other:tracks_) {
                if(!other.visible || t.id==other.id || t.person()!=other.person() ||
                   other.missed || other.score<t.score+.12f)continue;
                float cover=(t.box&other.box).area()/std::max(1.f,t.box.area());
                if(overlap(t.box,other.box)>.64f || (cover>.88f && t.box.area()>.40f*other.box.area())){
                    t.visible=false;t.hits=0;break;
                }
            }
        }
        for(auto& t:tracks_){t.lateral.expire(time);t.shoulder.expire(time);t.decide();}
        history.push_back({time,gray});
        while(history.size()>14 || time-history.front().time>420)history.pop_front();
        last=gray;
        lastTime=time;
        return cut;
    }
};
inline int category(int label) {
    switch(label){case 0:return 1;case 1:case 3:return 2;case 7:return 3;case 5:return 4;default:return 0;}
}
inline bool displayed(const Track& t,int flags){
    return t.visible && (flags&(1<<category(t.label))) && (t.person() || (flags&t.directionMask()));
}
inline vector<Track> displayOccluders(const vector<Track>& tracks,int flags){
    vector<Track> out;
    for(const auto& t:tracks)if(displayed(t,flags))out.push_back(t);
    return out;
}
inline void paint(cv::Mat& rgba, cv::Size ref, const vector<Track>& tracks,int flags=65535,int lead=-1) {
    const float sx=float(rgba.cols)/ref.width, sy=float(rgba.rows)/ref.height;
    const float unit=rgba.rows/720.f;
    int weight=std::max(1,cvRound(3*unit));
    const int gap=std::max(2,cvRound(5*unit));
    const cv::Scalar orange(255,165,0,255);
    static const auto glow=[](){
        std::array<unsigned char,128*128> a{};
        for(int y=0;y<128;++y)for(int x=0;x<128;++x){
            // Fade in from all four edges. The middle stays clear at any aspect ratio.
            auto rim=[](int t){
                float z=std::max(0.f,1.f-std::min(t,127-t)/40.f);
                return z*z*(2.f-z);
            };
            float u=rim(x),v=rim(y);
            a[y*128+x]=cvRound(255*(1.f-(1.f-.62f*u)*(1.f-.62f*v)));
        }
        return a;
    }();
    for(const auto& t:tracks){
        const int kind=category(t.label);
        if(!displayed(t,flags))continue;
        const auto& b=t.box;
        int x0=cvRound(b.x*sx),y0=cvRound(b.y*sy),x1=cvRound(b.br().x*sx),y1=cvRound(b.br().y*sy);
        int w=x1-x0,h=y1-y0;
        if(w<2 || h<2)continue;
        auto color=kind==1?cv::Scalar(88,229,155,255):kind==2?cv::Scalar(206,154,255,255):cv::Scalar(32,217,255,255);
        if(flags&64){
            const int r=int(color[0]),g=int(color[1]),bl=int(color[2]);
            int dx=std::max(1,8388608/w);
            int start=std::max(0,x0),end=std::min(x1,rgba.cols);
            for(int y=std::max(0,y0);y<std::min(y1,rgba.rows);++y){
                auto* line=rgba.ptr<cv::Vec4b>(y);
                const auto* lut=glow.data()+128*(((y-y0)*128+64)/h);
                int u=(start-x0)*dx+dx/2;
                for(int x=start;x<end;++x,u+=dx){
                    int alpha=lut[std::min(127,u>>16)];
                    if(!alpha)continue;
                    auto& px=line[x];
                    px[0]+=((r-px[0])*alpha)>>8;px[1]+=((g-px[1])*alpha)>>8;px[2]+=((bl-px[2])*alpha)>>8;
                }
            }
        }
        cv::rectangle(rgba,cv::Point(x0,y0),cv::Point(x1,y1),color,weight,cv::LINE_8);
        if(flags&128){
            int lx=std::max(2,cvRound(std::min(.22f*w,24*unit)));
            int ly=std::max(2,cvRound(std::min(.22f*h,24*unit)));
            for(int dx:{1,-1})for(int dy:{1,-1}){
                const cv::Point p((dx==1?x0:x1)-dx*gap,(dy==1?y0:y1)-dy*gap);
                cv::line(rgba,p,p+cv::Point(lx*dx,0),orange,weight);
                cv::line(rgba,p,p+cv::Point(0,ly*dy),orange,weight);
            }
        }
        bool side=t.nonLongitudinal();
        bool target=(!side && t.id==lead && (flags&2048));
        if(target || (side && w>=54*unit) || ((kind==3 || kind==4) && w>=24*unit)){
            const char* name=t.stationary()?"STILL":side?t.lateral.label():target?(kind==3?"LEAD  TRUCK":kind==4?"LEAD  BUS":"LEAD"):(kind==3?"TRUCK":"BUS");
            if(target)color=cv::Scalar(53,255,183,255);
            if(side)color=t.directionMask()==8192?cv::Scalar(255,183,90,255):
                          t.directionMask()==16384?cv::Scalar(164,184,198,255):cv::Scalar(182,207,238,255);
            double size=std::max(.32f,unit*.46f);
            int base=0;
            auto dim=cv::getTextSize(name,cv::FONT_HERSHEY_SIMPLEX,size,1,&base);
            int left=std::clamp(target?(x0+x1-dim.width-8)/2:x0,0,std::max(0,rgba.cols-dim.width-8));
            int bottom=std::max(dim.height+6,y0-gap-weight-2);
            cv::rectangle(rgba,cv::Rect(left,bottom-dim.height-6,dim.width+8,dim.height+6),color,-1);
            cv::putText(rgba,name,{left+4,bottom-3},cv::FONT_HERSHEY_SIMPLEX,size,{5,19,24,255},1,cv::LINE_AA);
        }
    }
}
} // namespace rv
