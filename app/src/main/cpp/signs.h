#pragma once
#include "tracker.h"
#include "curve.h"
#include <opencv2/video/tracking.hpp>
#include <opencv2/dnn.hpp>
#include <map>

namespace rv {
enum class SignKind {None,Speed,Yield,Priority,Stop,NoPassing,EndPassing,Railway,Pedestrian,Crossing,EndSpeed,EndPriority,EndAll,Radar,CurveLeft,CurveRight};
struct Sign {
    SignKind kind=SignKind::None;
    int value=0,label=-1;
    float confidence=0;
    Rect box; // normalized image coordinates
};
// Refine only a neurally detected chevron. Paint color never creates a box or a
// sign. The middle of a > glyph lies to the right of its upper/lower wings.
inline bool refineChevronDirection(const cv::Mat& rgba,Sign& sign) {
    if(sign.label!=160 && sign.label!=161)return false;
    cv::Rect r(cvRound(sign.box.x*rgba.cols),cvRound(sign.box.y*rgba.rows),
               cvRound(sign.box.width*rgba.cols),cvRound(sign.box.height*rgba.rows));
    r&=cv::Rect(0,0,rgba.cols,rgba.rows);if(r.width<12 || r.height<12)return false;
    cv::Mat rgb,hsv;cv::resize(rgba(r),rgb,{64,64});cv::cvtColor(rgb,rgb,cv::COLOR_RGBA2RGB);cv::cvtColor(rgb,hsv,cv::COLOR_RGB2HSV);
    vector<Point> red;
    for(int y=3;y<61;y++)for(int x=3;x<61;x++){
        auto p=hsv.at<cv::Vec3b>(y,x);if((p[0]<12 || p[0]>167) && p[1]>100 && p[2]>65)red.push_back({float(x),float(y)});
    }
    if(red.size()<60)return false;
    float top=64,bottom=0;for(auto p:red){top=std::min(top,p.y);bottom=std::max(bottom,p.y);}
    if(bottom-top<18)return false;
    std::array<vector<float>,3> bins;
    for(auto p:red){float y=(p.y-top)/(bottom-top);if(y>.14f && y<.30f)bins[0].push_back(p.x);
        else if(y>.44f && y<.56f)bins[1].push_back(p.x);else if(y>.70f && y<.86f)bins[2].push_back(p.x);}
    for(auto& bin:bins)if(bin.size()<8)return false;
    // A ring has two separated red lobes in the middle row. Its median can
    // jump to either lobe; the centroid stays centered and rejects the ring.
    auto centroid=[](const vector<float>& xs){float total=0;for(float x:xs)total+=x;return total/xs.size();};
    float direction=centroid(bins[1])-(centroid(bins[0])+centroid(bins[2]))*.5f;
    if(std::abs(direction)<3)return false;
    sign.label=direction>0?160:161;
    sign.kind=direction>0?SignKind::CurveRight:SignKind::CurveLeft;
    return true;
}
inline SignKind signKind(int label,int& value) {
    value=0;
    static constexpr int speed[]={10,20,25,30,40,50,60,70,80,90,100,110,120};
    if(label>=55 && label<=67){value=speed[label-55];return SignKind::Speed;}
    switch(label){
        case 160:return SignKind::CurveRight;
        case 161:return SignKind::CurveLeft;
        case 0:case 1:case 2:case 3:return SignKind::None; // no triangular bend warnings
        case 171:return SignKind::Radar;
        case 172:value=5;return SignKind::Speed;
        case 173:value=35;return SignKind::Speed;
        case 174:value=130;return SignKind::Speed;
        case 34:return SignKind::Yield; case 35:return SignKind::Stop;
        case 36:case 23:case 148:return SignKind::Priority;
        case 37:return SignKind::EndPriority;
        case 53:return SignKind::NoPassing;case 71:return SignKind::EndPassing;
        case 26:case 27:case 28:return SignKind::Railway;
        case 15:return SignKind::Pedestrian;case 108:return SignKind::Crossing;
        case 70:return SignKind::EndSpeed;case 69:return SignKind::EndAll;
        default:return SignKind::None;
    }
}
inline bool attachedToVehicle(const Sign& sign,const vector<Detection>& vehicles,cv::Size bounds) {
    if(sign.kind!=SignKind::Speed)return false;
    Point c=center(sign.box);
    for(const auto& v:vehicles) {
        if(v.label!=2 && v.label!=5 && v.label!=7)continue;
        Rect b(v.box.x/bounds.width,v.box.y/bounds.height,v.box.width/bounds.width,v.box.height/bounds.height);
        // Reject all posted-limit lookalikes attached to a vehicle body, including
        // multiple different numbers. Signs genuinely above the vehicle stay eligible.
        if(b.contains(c) && c.y>b.y+b.height*.14f && sign.box.area()<b.area()*.22f)return true;
    }
    return false;
}
class SpeedReader {
    cv::dnn::Net net;
    int read(const cv::Mat& rgba,const Rect& box,float px,float py) {
        cv::Rect crop(cvRound((box.x+box.width*px)*rgba.cols),cvRound((box.y+box.height*py)*rgba.rows),
            cvRound(box.width*(1-2*px)*rgba.cols),cvRound(box.height*(1-2*py)*rgba.rows));
        crop&=cv::Rect(0,0,rgba.cols,rgba.rows);
        if(crop.width<14 || crop.height<10)return -1;
        cv::Mat gray;cv::cvtColor(rgba(crop),gray,cv::COLOR_RGBA2GRAY);
        auto input=cv::dnn::blobFromImage(gray,1./127.5,{100,32},cv::Scalar(127.5),false,false);
        net.setInput(input);auto output=net.forward();
        if(output.dims!=3 || output.size[1]!=1 || output.size[2]!=37)return -1;
        std::string text;int previous=-1;float confidence=1;
        for(int i=0;i<output.size[0];i++){
            auto row=output.ptr<float>(i,0);
            int best=int(std::max_element(row,row+37)-row);
            if(best && best!=previous){
                if(best>10)return -1; // Reject units, letters, decimals and other text.
                float denominator=0;for(int k=0;k<37;k++)denominator+=std::exp(row[k]-row[best]);
                confidence=std::min(confidence,1/denominator);
                text.push_back(char('0'+best-1));
            }
            previous=best;
        }
        if(text.size()<1 || text.size()>3 || text[0]=='0' || confidence<.68f)return -1;
        int value=std::stoi(text);
        return value>=5 && value<=200 && value%5==0?value:-1;
    }
public:
    explicit SpeedReader(const std::string& path){
        net=cv::dnn::readNetFromONNX(path+"/speed-digits.onnx");
        if(net.empty())throw std::runtime_error("Cannot load speed number reader");
        net.setPreferableBackend(cv::dnn::DNN_BACKEND_OPENCV);
        net.setPreferableTarget(cv::dnn::DNN_TARGET_CPU);
    }
    int number(const cv::Mat& rgba,const Rect& box){
        // Two independent crop margins must agree. Classification confidence
        // alone cannot establish the printed number (e.g. 30 versus 60).
        // Coarse full-scene boxes can put the number a few pixels too high.
        // Try bounded vertical registration; every accepted reading still needs
        // agreement between two crop margins and the same character confidence.
        for(float offset:{0.f,.08f,-.08f}){
            Rect aligned=box;aligned.y+=box.height*offset;
            for(auto margins:std::array<std::array<float,2>,2>{{{{.18f,.20f}},{{.25f,.28f}}}}){
                int a=read(rgba,aligned,.14f,margins[0]);
                if(a<0)continue;
                int b=read(rgba,aligned,.18f,margins[1]);
                if(a==b)return a;
            }
        }
        return -1;
    }
};

// Color is only a proposal mechanism. Every crop must still pass the full
// neural classifier; neither color nor geometry emits a sign by itself.
class SignRegions {
public:
    static vector<cv::Rect> propose(const cv::Mat& rgba,const vector<Detection>& vehicles,cv::Size bounds) {
        cv::Mat rgb,hsv;
        int width=std::min(960,rgba.cols);
        float scale=float(width)/rgba.cols;
        cv::resize(rgba,rgb,{width,cvRound(rgba.rows*scale)},0,0,cv::INTER_AREA);
        cv::cvtColor(rgb,rgb,cv::COLOR_RGBA2RGB);cv::cvtColor(rgb,hsv,cv::COLOR_RGB2HSV);
        std::array<cv::Mat,3> masks;for(auto& mask:masks)mask=cv::Mat::zeros(hsv.size(),CV_8U);
        for(int y=3;y<hsv.rows*.80f;y++){
            auto row=hsv.ptr<cv::Vec3b>(y);
            for(int x=3;x<hsv.cols-3;x++){
                int h=row[x][0],sat=row[x][1],v=row[x][2];
                if(sat<=55 || v<=60)continue;
                if(h<11 || h>168)masks[0].at<uchar>(y,x)=255;
                else if(h>95 && h<132)masks[1].at<uchar>(y,x)=255;
                else if(h>20 && h<37)masks[2].at<uchar>(y,x)=255;
            }
        }
        vector<vector<cv::Point>> contours;vector<int> colors;int colorIndex=0;
        for(auto& mask:masks){
            cv::morphologyEx(mask,mask,cv::MORPH_CLOSE,cv::Mat::ones(3,3,CV_8U));
            vector<vector<cv::Point>> color;cv::findContours(mask,color,cv::RETR_EXTERNAL,cv::CHAIN_APPROX_SIMPLE);
            contours.insert(contours.end(),color.begin(),color.end());
            colors.insert(colors.end(),color.size(),colorIndex++);
        }
        vector<std::pair<float,cv::Rect>> ranked;
        auto proposeTile=[&](float x,float y,float side,float score,float context){
            int size=std::max(28,cvRound(side*context/scale));
            cv::Rect crop(cvRound(x/scale)-size/2,cvRound(y/scale)-size/2,size,size);
            crop&=cv::Rect(0,0,rgba.cols,rgba.rows);
            if(crop.width>=20 && crop.height>=20)ranked.emplace_back(score,crop);
        };
        for(size_t ci=0;ci<contours.size();ci++){
            auto& c=contours[ci];bool red=colors[ci]==0;
            auto r=cv::boundingRect(c);float ratio=float(r.width)/r.height;
            // Small signs mounted on the same post can touch after downsampling.
            // Sample separate, overlapping tiles instead of rejecting the whole
            // tall red component. Every tile still needs neural confirmation.
            if(red && r.width>=5 && r.width<width*.09f && ratio>=.13f && ratio<.68f &&
               r.height<hsv.rows*.38f && cv::contourArea(c)>r.area()*.11f){
                int count=std::min(7,cvRound(r.height/float(r.width))+1);
                for(int j=0;j<count;j++){
                    float y=r.y+r.width*.5f+(r.height-r.width)*j/std::max(1,count-1);
                    proposeTile(r.x+r.width*.5f,y,r.width,r.width*1.6f,2.2f);
                }
            }
            if(r.width<5 || r.height<5 || r.width>width*.22f || r.height>hsv.rows*.38f ||
               ratio<.43f || ratio>1.8f || cv::contourArea(c)<r.area()*(red?.12f:.40f))continue;
            vector<cv::Point> hull;cv::convexHull(c,hull);
            if(cv::contourArea(hull)<r.area()*.45f || cv::contourArea(c)<cv::contourArea(hull)*(red?.24f:.67f))continue;
            bool onVehicle=false;
            for(auto& v:vehicles){
                Rect b(v.box.x*width/bounds.width,v.box.y*hsv.rows/bounds.height,
                       v.box.width*width/bounds.width,v.box.height*hsv.rows/bounds.height);
                if(b.contains(Point(r.x+r.width*.5f,r.y+r.height*.5f)) && r.y>b.y+b.height*.14f)onVehicle=true;
            }
            if(onVehicle)continue;
            int side=std::max(r.width,r.height);
            int cropSize=std::min(std::max(28,cvRound(side*3.2f)),std::min(rgba.cols,rgba.rows));
            cropSize=cvRound(cropSize/scale);
            cv::Rect crop(cvRound((r.x+r.width*.5f)/scale)-cropSize/2,
                          cvRound((r.y+r.height*.5f)/scale)-cropSize/2,cropSize,cropSize);
            crop&=cv::Rect(0,0,rgba.cols,rgba.rows);
            float score=(red?1.6f:1.f)*std::sqrt(float(r.area()))*(1.f-.35f*std::abs(std::log(ratio)));
            ranked.emplace_back(score,crop);
        }
        // White end-of-restriction signs lack a red/blue/yellow border.
        // Round edges and a light neutral face nominate a crop, never a label.
        cv::Mat gray,edges;cv::cvtColor(rgb,gray,cv::COLOR_RGB2GRAY);
        cv::Canny(gray,edges,55,120);
        vector<vector<cv::Point>> circles;
        cv::findContours(edges,circles,cv::RETR_LIST,cv::CHAIN_APPROX_SIMPLE);
        // A black cancellation stripe reaches the rim and splits the white face
        // into two open semicircles. Reconnect that stripe in the proposal mask;
        // the neural classifier still sees the untouched RGB crop.
        cv::Mat neutral;cv::inRange(hsv,cv::Scalar(0,0,105),cv::Scalar(180,75,255),neutral);
        for(int kernel:{5,11}){
            cv::Mat joined;cv::morphologyEx(neutral,joined,cv::MORPH_CLOSE,
                cv::getStructuringElement(cv::MORPH_ELLIPSE,{kernel,kernel}));
            vector<vector<cv::Point>> repaired;
            cv::findContours(joined,repaired,cv::RETR_EXTERNAL,cv::CHAIN_APPROX_SIMPLE);
            circles.insert(circles.end(),repaired.begin(),repaired.end());
        }
        for(const auto& c:circles){
            auto r=cv::boundingRect(c);float ratio=float(r.width)/r.height;
            if(c.size()<8 || r.width<8 || r.height<8 || r.width>width*.13f ||
               r.height>hsv.rows*.25f || r.y+r.height>hsv.rows*.85f || ratio<.65f || ratio>1.5f)continue;
            double area=cv::contourArea(c),perimeter=cv::arcLength(c,true);
            if(area<r.area()*.50 || perimeter<=0 || 4*CV_PI*area/(perimeter*perimeter)<.55)continue;
            int light=0,samples=0;
            for(int j=1;j<=4;j++)for(int i=1;i<=4;i++){
                auto v=hsv.at<cv::Vec3b>(r.y+r.height*j/5,r.x+r.width*i/5);
                light+=v[1]<75 && v[2]>100;samples++;
            }
            if(light<samples*.60f)continue;
            bool onVehicle=false;
            for(const auto& v:vehicles){
                Rect b(v.box.x*width/bounds.width,v.box.y*hsv.rows/bounds.height,
                       v.box.width*width/bounds.width,v.box.height*hsv.rows/bounds.height);
                if(b.contains(Point(r.x+r.width*.5f,r.y+r.height*.5f)) && r.y>b.y+b.height*.14f)onVehicle=true;
            }
            if(!onVehicle)proposeTile(r.x+r.width*.5f,r.y+r.height*.5f,std::max(r.width,r.height),
                                      std::sqrt(float(r.area())),2.2f);
        }
        std::sort(ranked.begin(),ranked.end(),[](auto& a,auto& b){return a.first>b.first;});
        vector<cv::Rect> out;
        for(auto& entry:ranked){
            bool duplicate=false;for(auto& r:out){
                Point a(r.x+r.width*.5f,r.y+r.height*.5f),b(entry.second.x+entry.second.width*.5f,entry.second.y+entry.second.height*.5f);
                if(length(a-b)<.22f*std::min(r.width,entry.second.width) &&
                   (r&entry.second).area()>.7f*std::min(r.area(),entry.second.area()))duplicate=true;
            }
            if(!duplicate)out.push_back(entry.second);
            if(out.size()==32)break;
        }
        return out;
    }
};
class SignModel {
    ncnn::Net net;
    mutable SpeedReader digits;
    mutable unsigned cycle=0, cursor=0;
    mutable vector<Sign> recent;
    mutable int misses=0;
    struct Tile {cv::Rect source,target;};
public:
    SignModel(const std::string& dir,bool gpu) : digits(dir) {
        net.opt.num_threads=1;net.opt.openmp_blocktime=0;
        net.opt.use_vulkan_compute=gpu;net.opt.use_fp16_arithmetic=false;
        if(net.load_param((dir+"/signs.param").c_str()) || net.load_model((dir+"/signs.bin").c_str()))
            throw std::runtime_error("Cannot load traffic sign model");
    }
    void reset(){cycle=cursor=0;recent.clear();misses=0;}
    vector<Sign> detect(const cv::Mat& rgba,const vector<Detection>& vehicles,cv::Size bounds) const {
        constexpr int edge=320;
        vector<Tile> tiles;
        cv::Mat canvas(edge,edge,CV_8UC4,cv::Scalar(114,114,114,255));
        auto proposals=SignRegions::propose(rgba,vehicles,bounds);
        if(!recent.empty())std::stable_sort(proposals.begin(),proposals.end(),[&](const auto& a,const auto& b){
            auto tracked=[&](const cv::Rect& r){
                Point c((r.x+r.width*.5f)/rgba.cols,(r.y+r.height*.5f)/rgba.rows);
                for(auto& sign:recent)if(length(c-center(sign.box))<std::max(.045f,sign.box.height*1.1f))return true;
                return false;
            };
            return tracked(a)>tracked(b);
        });
        // Keep full-scene coverage for white/end signs and imperfect color masks.
        // Between those scans, small roadside signs receive their own detailed tile.
        if(proposals.empty() || cycle++%4==3){
            float scale=float(edge)/std::max(rgba.cols,rgba.rows);
            int w=cvRound(rgba.cols*scale),h=cvRound(rgba.rows*scale);
            tiles.push_back({{0,0,rgba.cols,rgba.rows},{(edge-w)/2,(edge-h)/2,w,h}});
        } else {
            vector<size_t> chosen;
            // Always inspect the two strongest candidates; rotate the remaining
            // slots so a small distant sign cannot be starved by larger clutter.
            for(size_t i=0;i<std::min<size_t>(2,proposals.size());i++)chosen.push_back(i);
            size_t rest=proposals.size()>2?proposals.size()-2:0;
            for(size_t i=0;i<std::min<size_t>(2,rest);i++)chosen.push_back(2+(cursor+i)%rest);
            if(rest)cursor=(cursor+2)%rest;
            for(size_t i=0;i<chosen.size();i++) {
                auto src=proposals[chosen[i]];int cell=160;
                float scale=float(cell-8)/std::max(src.width,src.height);
                int w=cvRound(src.width*scale),h=cvRound(src.height*scale);
                tiles.push_back({src,{int(i%2)*cell+(cell-w)/2,int(i/2)*cell+(cell-h)/2,w,h}});
            }
        }
        for(auto& tile:tiles)cv::resize(rgba(tile.source),canvas(tile.target),tile.target.size(),0,0,cv::INTER_LINEAR);
        auto input=ncnn::Mat::from_pixels(canvas.data,ncnn::Mat::PIXEL_RGBA2RGB,edge,edge);
        constexpr float norm[]={1.f/255,1.f/255,1.f/255};input.substract_mean_normalize(nullptr,norm);
        ncnn::Mat output;auto ex=net.create_extractor();
        if(ex.input("in0",input) || ex.extract("out0",output) || output.dims!=2 ||
           output.w!=2100 || (output.h!=175 && output.h!=179 && output.h!=180) || output.elempack!=1)
            throw std::runtime_error("Unexpected traffic sign model output");
        vector<Sign> candidates;
        for(int i=0;i<output.w;i++) {
            int best=0;float score=output.row(4)[i];
            for(int c=1;c<output.h-4;c++)if(output.row(c+4)[i]>score){score=output.row(c+4)[i];best=c;}
            if(score<.55f)continue;
            int value;auto kind=signKind(best,value);if(kind==SignKind::None)continue;
            float cx=output.row(0)[i],cy=output.row(1)[i],bw=output.row(2)[i],bh=output.row(3)[i];
            if(!std::isfinite(cx+cy+bw+bh) || bw<2 || bh<2)continue;
            for(auto& tile:tiles){
                Rect target=tile.target, box(cx-bw*.5f,cy-bh*.5f,bw,bh);
                if(!target.contains(Point(cx,cy)) || (target&box).area()<box.area()*.88f)continue;
                float sx=float(tile.source.width)/target.width,sy=float(tile.source.height)/target.height;
                Rect original((box.x-target.x)*sx+tile.source.x,(box.y-target.y)*sy+tile.source.y,bw*sx,bh*sy);
                original.x/=rgba.cols;original.width/=rgba.cols;original.y/=rgba.rows;original.height/=rgba.rows;
                Sign sign{kind,value,best,score,original&Rect(0,0,1,1)};
                if(sign.box.width<.003f || sign.box.height<.006f || sign.box.width>.5f || sign.box.height>.65f ||
                   attachedToVehicle(sign,vehicles,bounds))continue;
                candidates.push_back(sign);break;
            }
        }
        std::sort(candidates.begin(),candidates.end(),[](auto& a,auto& b){return a.confidence>b.confidence;});
        vector<Sign> selected;
        for(auto& sign:candidates){
            bool duplicate=false;
            for(auto& a:selected){float area=(sign.box&a.box).area();if(area/std::max(1e-8f,sign.box.area()+a.box.area()-area)>.4f){duplicate=true;break;}}
            if(!duplicate)selected.push_back(sign);
            if(selected.size()>=16)break;
        }
        vector<Sign> readable;
        for(auto& sign:selected){
            if((sign.label==160 || sign.label==161) && !refineChevronDirection(rgba,sign))continue;
#ifdef ROADVIEW_SIGN_QA
            fprintf(stderr,"candidate label=%d confidence=%.3f x=%.3f y=%.3f w=%.3f h=%.3f number=%d\n",sign.label,sign.confidence,sign.box.x,sign.box.y,sign.box.width,sign.box.height,sign.kind==SignKind::Speed?digits.number(rgba,sign.box):-1);
#endif
            if(sign.kind==SignKind::Speed || sign.kind==SignKind::EndSpeed){
                // The public classifier can confuse end-of-overtaking with
                // end-of-speed. Only a verified printed number may clear speed.
                int number=digits.number(rgba,sign.box);if(number<0)continue;sign.value=number;
            }
            readable.push_back(sign);
        }
        // Keep a neural sign candidate under inspection while its number is
        // still too small for OCR. This only prioritizes the next crop; it does
        // not display or confirm the sign before the number checks succeed.
        if(!selected.empty()){recent=selected;misses=0;}else if(++misses>4)recent.clear();
        return readable;
    }
};

// A small, independent flow measurement used only for the lifetime of the sign
// row. It is not vehicle speed and never controls steering or braking.
class RoadProgress {
    cv::Mat previous;
    int64_t last=0;
public:
    void reset(){previous.release();last=0;}
    float advance(const cv::Mat& gray,const vector<Track>& vehicles,int64_t time,float horizon) {
        cv::Mat small;cv::resize(gray,small,{320,180},0,0,cv::INTER_AREA);
        float progress=0;
        if(!previous.empty() && time>last && time-last<250) {
            cv::Mat mask=cv::Mat::zeros(small.size(),CV_8U);
            int top=std::clamp(cvRound((horizon+.12f)*180),90,155);
            cv::rectangle(mask,{20,top,280,180-top},255,cv::FILLED);
            for(auto& v:vehicles)if(v.visible) {
                Rect r(v.box.x*320/gray.cols,v.box.y*180/gray.rows,v.box.width*320/gray.cols,v.box.height*180/gray.rows);
                cv::rectangle(mask,r&Rect(0,0,320,180),0,cv::FILLED);
            }
            vector<Point> p,q,b;vector<uchar> ok,back;vector<float> err;
            cv::goodFeaturesToTrack(previous,p,48,.025,12,mask);
            if(p.size()>=12){
                cv::calcOpticalFlowPyrLK(previous,small,p,q,ok,err,{15,15},2);
                cv::calcOpticalFlowPyrLK(small,previous,q,b,back,err,{15,15},2);
                vector<float> dy,left,right;
                for(size_t i=0;i<p.size();i++)if(ok[i] && back[i] && length(p[i]-b[i])<1.3f){
                    auto d=q[i]-p[i];if(d.y<-.4f || d.y>18 || std::abs(d.x)>22)continue;
                    dy.push_back(d.y);
                    if(p[i].x<140)left.push_back(d.x);
                    if(p[i].x>180)right.push_back(d.x);
                }
                if(dy.size()>=10 && left.size()>=3 && right.size()>=3 &&
                   median(left)<.3f && median(right)>-.3f && median(right)-median(left)>.15f)
                    progress=std::max(0.f,median(dy))/180;
            }
        }
        previous=small;last=time;return progress;
    }
};

// Follow the far edge of the zebra until it exits the bottom of the camera.
// A missing sign, elapsed time, pause or a short occlusion is not passage.
class CrossingPass {
    PaintPaths paint;
    cv::Mat previous;
    int64_t last=0,lastPaint=-1;
    float far=-1,firstFar=-1;
    int observations=0;
public:
    void reset(){previous.release();last=0;lastPaint=-1;far=firstFar=-1;observations=0;}
    float farEdge()const{return far;}
    bool update(const cv::Mat& gray,const cv::Mat& rgba,int64_t time){
        cv::Mat small;cv::resize(gray,small,{320,180},0,0,cv::INTER_AREA);
        if(last && (time<=last || time-last>250)){reset();}
        bool flowing=false;
        if(!previous.empty() && far>=0 && far<1.10f && time-lastPaint<700){
            cv::Mat mask=cv::Mat::zeros(small.size(),CV_8U);
            // Near the bottom, zebra corners leave the image before all of the
            // boundary does. Include more of the immediately preceding ground,
            // still requiring measured forward/backward-consistent movement.
            int top=std::clamp(cvRound(far*180)-(far>.88f?36:15),0,179),bottom=std::min(180,cvRound(far*180)+10);
            if(bottom>top)cv::rectangle(mask,{20,top,280,bottom-top},255,cv::FILLED);
            vector<Point> p,q,b;vector<uchar> ok,back;vector<float> err;
            cv::goodFeaturesToTrack(previous,p,48,.018,5,mask);
            if(p.size()>=5){
                cv::calcOpticalFlowPyrLK(previous,small,p,q,ok,err,{15,15},2);
                cv::calcOpticalFlowPyrLK(small,previous,q,b,back,err,{15,15},2);
                vector<float> motion;
                for(size_t i=0;i<p.size();i++)if(ok[i] && back[i] && length(p[i]-b[i])<1.1f &&
                     std::abs(q[i].x-p[i].x)<20 && q[i].y-p[i].y>-.5f && q[i].y-p[i].y<24)
                    motion.push_back(q[i].y-p[i].y);
                if(motion.size()>=5){
                    float dy=median(motion);
                    if(dy>.18f){far+=dy/180.f;flowing=true;}
                }
            }
        }
        paint.observe(gray,rgba,{});
        if(paint.crosswalk){
            float measured=paint.crosswalkFar;
            if(far<0 || time-lastPaint>700){
                far=firstFar=measured;observations=1;
            }else if(std::abs(far-measured)<.13f){
                // Use the actually visible edge; never advance with elapsed time.
                far=measured;observations++;
            }
            lastPaint=time;
        }
        bool passed=flowing && observations>=3 && far>=.985f && far-firstFar>.06f && time-lastPaint<700;
        if(passed){far=firstFar=-1;observations=0;lastPaint=-1;}
        else if(lastPaint>=0 && time-lastPaint>700){far=firstFar=-1;observations=0;}
        previous=small;last=time;
        return passed;
    }
};

class SignTimeline {
public:
    struct Item {
        Sign sign;
        int hits=1;
        int64_t first=0,seen=0;
        float firstHeight=0,maxHeight=0,passedAt=-1;
        bool active=false,gap=false;
        int64_t confirmed=-1;
        bool retired=false,enteredCurve=false,replacedCurve=false;
        float straightProgress=0;
        int64_t unseenMovingMs=0;
    };
private:
    vector<Item> items;
    float progress=0;
    int64_t crossingPassedAt=-1;
    int64_t junctionPassedAt=-1,railwayPassedAt=-1;
    vector<Sign> speedHistory;
    Sign rememberedSpeed,rememberedPassing;
    int64_t speedSeen=-1;
    bool markingRestriction=false;
    int64_t lastAdvance=-1,lastMovement=-1;
    int64_t markingSince=-1,lastMarking=-1,passingSuppressedAt=-1;
    LaneCurve::Style timedMarking=LaneCurve::Unknown;
    bool passingSuppressed=false;
    uint32_t displayMask=0x1ffff;
    // Seconds: persistent speed/passing have no expiry. Other signs always do.
    std::array<int,17> lifetimes{{0,0,10,10,10,0,3,10,5,5,5,3,3,10,2,2,0}};
    int64_t lifetime(SignKind kind)const{return int64_t(lifetimes[size_t(kind)])*1000;}
    static bool junction(SignKind k){return k==SignKind::Yield || k==SignKind::Priority || k==SignKind::Stop;}
    void clear(SignKind k){
        if(k==SignKind::NoPassing)rememberedPassing={};
        for(auto& i:items)if(i.sign.kind==k){i.active=false;i.retired=true;}
    }
    void confirmedEvent(const Sign& s,int64_t time,int64_t first){
        if(s.kind==SignKind::CurveLeft || s.kind==SignKind::CurveRight){
            auto opposite=s.kind==SignKind::CurveLeft?SignKind::CurveRight:SignKind::CurveLeft;
            for(auto& i:items)if(i.sign.kind==opposite){i.active=false;i.retired=true;i.replacedCurve=true;}
        }
        if(s.kind==SignKind::NoPassing && first>passingSuppressedAt){
            passingSuppressed=false;
            rememberedPassing=s;
            // A newly confirmed sign starts a new observation interval. An old
            // still-visible panel cannot re-arm a retired restriction.
            markingSince=time;
        }
        if(s.kind==SignKind::Speed){
            if(rememberedSpeed.kind==SignKind::Speed && rememberedSpeed.value!=s.value){
                speedHistory.push_back(rememberedSpeed);
                if(speedHistory.size()>8)speedHistory.erase(speedHistory.begin());
            }
            rememberedSpeed=s;speedSeen=time;
        }
        if(s.kind==SignKind::EndSpeed){
            Sign previous;
            if(rememberedSpeed.kind==SignKind::Speed && rememberedSpeed.value==s.value && !speedHistory.empty()){
                previous=speedHistory.back();speedHistory.pop_back();
            }
            rememberedSpeed=previous.kind==SignKind::Speed && previous.value>s.value?previous:Sign{};
            speedSeen=time;clear(SignKind::Speed);
            if(rememberedSpeed.kind!=SignKind::Speed)speedHistory.clear();
        }
        if(s.kind==SignKind::EndPassing)clear(SignKind::NoPassing);
        if(s.kind==SignKind::EndPriority)clear(SignKind::Priority);
        if(s.kind==SignKind::EndAll){rememberedSpeed={};speedHistory.clear();clear(SignKind::Speed);clear(SignKind::NoPassing);}
    }
public:
    void configure(uint32_t mask,const int* seconds,int count){
        displayMask=mask;
        for(int i=1;i<std::min(count,16);++i)
            if(i!=int(SignKind::Speed) && i!=int(SignKind::NoPassing))lifetimes[i]=std::clamp(seconds[i],1,30);
    }
    void reset(){items.clear();progress=0;crossingPassedAt=junctionPassedAt=railwayPassedAt=-1;speedHistory.clear();rememberedSpeed=rememberedPassing={};speedSeen=-1;markingRestriction=false;lastAdvance=lastMovement=-1;markingSince=lastMarking=passingSuppressedAt=-1;timedMarking=LaneCurve::Unknown;passingSuppressed=false;}
    // Display policy, not a legal permission decision. Require a supported
    // adjacent lane across the left divider; road edges never count as dividers.
    // Missing geometry breaks the consecutive observation interval.
    void leftMarking(bool known,bool physicalEdge,LaneCurve::Style style,bool anotherLane,int64_t time){
        bool eligible=known && !physicalEdge && (anotherLane || style==LaneCurve::Dashed) &&
            (style==LaneCurve::Solid || style==LaneCurve::Dashed);
        bool continuous=lastMarking>=0 && time>=lastMarking && time-lastMarking<=250;
        lastMarking=time;
        if(!eligible){timedMarking=LaneCurve::Unknown;markingSince=-1;markingRestriction=false;return;}
        if(!continuous || timedMarking!=style || markingSince<0){
            timedMarking=style;markingSince=time;
        }
        if(style==LaneCurve::Solid){
            if(time-markingSince>5000){markingRestriction=true;passingSuppressed=false;}
        }else if(time-markingSince>=2000){
            markingRestriction=false;
            if(!passingSuppressed){
                passingSuppressed=true;passingSuppressedAt=time;clear(SignKind::NoPassing);
            }
        }
    }
    void passedJunction(int64_t time){junctionPassedAt=time;clear(SignKind::Yield);clear(SignKind::Priority);clear(SignKind::Stop);}
    void passedRailway(int64_t time){railwayPassedAt=time;clear(SignKind::Railway);}
    void passedCrossing(int64_t time){
        crossingPassedAt=time;
        passedJunction(time);
        items.erase(std::remove_if(items.begin(),items.end(),[](const auto& i){
            return i.sign.kind==SignKind::Pedestrian || i.sign.kind==SignKind::Crossing;
        }),items.end());
    }
    void observe(const vector<Sign>& observations,int64_t time) {
        SignKind curve=SignKind::None;float bestCurve=0;
        for(const auto& s:observations)if((s.kind==SignKind::CurveLeft || s.kind==SignKind::CurveRight) && s.confidence>bestCurve){curve=s.kind;bestCurve=s.confidence;}
        for(auto& s:observations){
            if((s.kind==SignKind::CurveLeft || s.kind==SignKind::CurveRight) && s.kind!=curve)continue;
            if(s.kind==SignKind::NoPassing && time<=passingSuppressedAt)continue;
            if((s.kind==SignKind::Pedestrian || s.kind==SignKind::Crossing) && time<=crossingPassedAt)continue;
            if(junction(s.kind) && time<=junctionPassedAt)continue;
            if(s.kind==SignKind::Railway && time<=railwayPassedAt)continue;
            Item* match=nullptr;float closest=1;
            for(auto& i:items)if(i.sign.kind==s.kind && i.sign.value==s.value && time-i.seen<4500){
                float distance=length(center(i.sign.box)-center(s.box));
                if(distance<.34f && distance<closest){match=&i;closest=distance;}
            }
            if(!match){items.push_back({s,1,time,time,s.box.height,s.box.height,-1,false,false});continue;}
            if(time<=match->seen)continue;
            if(match->replacedCurve){*match=Item{s,1,time,time,s.box.height,s.box.height,-1,false,false};continue;}
            match->sign=s;match->seen=time;match->hits++;match->maxHeight=std::max(match->maxHeight,s.box.height);
            match->unseenMovingMs=0;
            match->passedAt=-1;match->gap=false;
            if(!match->retired && match->confirmed<0 && match->hits>=2 && time-match->first>=120){
                match->active=true;match->confirmed=time;
                confirmedEvent(s,time,match->first);
            }
            if(match->active && s.kind==SignKind::Speed && rememberedSpeed.value==s.value)speedSeen=time;
        }
        if(items.size()>32)items.erase(items.begin(),items.begin()+int(items.size()-32));
    }
    // bend: -1 unknown, 0 straight with lane support, 1 measured bend.
    void advance(int64_t time,float measuredProgress,bool corridor,int bend=-1) {
        int64_t dt=lastAdvance<0?0:time-lastAdvance;
        if(dt<0 || dt>250)dt=0; // source discontinuity is not elapsed travel
        lastAdvance=time;
        if(measuredProgress>.0001f)lastMovement=time;
        bool moving=lastMovement>=0 && time-lastMovement<=350;
        progress+=std::clamp(measuredProgress,0.f,.1f);
        bool immediateRailwayPassed=false;
        for(auto& i:items){
            if(!i.active)continue;
            auto& box=i.sign.box;
            if(i.sign.kind==SignKind::Yield || i.sign.kind==SignKind::Priority){
                if(moving && time>i.seen)i.unseenMovingMs+=std::min(dt,time-i.seen);
                if(i.unseenMovingMs>=lifetime(i.sign.kind)){i.active=false;i.retired=true;continue;}
            }
            bool side=box.x<.14f || box.br().x>.86f || box.br().y>.62f;
            bool approached=i.maxHeight>.045f || i.maxHeight>i.firstHeight*1.35f;
            if(time-i.seen>1100 && i.passedAt<0 && side && approached)i.passedAt=progress;
            if(i.passedAt>=0) {
                if(!corridor)i.gap=true;
                float moved=progress-i.passedAt;
                // Prefer a regained lane corridor after the intersection. When
                // no markings are available, use conservative visual passage.
                // This is an estimate; it is not map-based junction confirmation.
                if(junction(i.sign.kind) && ((i.gap && corridor && moved>.16f) || moved>.65f)){
                    i.active=false;i.retired=true;junctionPassedAt=time;
                }
                // A distant railway warning is not the crossing location.
                // Only an approached immediate crossing marker (St Andrew's
                // cross) plus measured passage can end the railway reminder.
                // This remains a visual estimate, not mapped track/barrier geometry.
                if(i.sign.kind==SignKind::Railway && i.sign.label==28 && moved>.35f)
                    immediateRailwayPassed=true;
            }
            if(i.sign.kind==SignKind::CurveLeft || i.sign.kind==SignKind::CurveRight){
                if(time-i.seen>=lifetime(i.sign.kind)){i.active=false;i.retired=true;continue;}
                if(bend==1){i.enteredCurve=true;i.straightProgress=0;}
                else if(bend==0 && i.enteredCurve)i.straightProgress+=std::clamp(measuredProgress,0.f,.1f);
                else i.straightProgress=0;
                if(i.enteredCurve && i.straightProgress>.18f){i.active=false;i.retired=true;}
            }
            // Passage estimators can miss an unmarked junction, zebra or rail
            // crossing. These reminders have a finite unseen fallback as well.
            bool local=i.sign.kind==SignKind::Stop || i.sign.kind==SignKind::Railway ||
                i.sign.kind==SignKind::Pedestrian || i.sign.kind==SignKind::Crossing;
            if(local && time-i.seen>=lifetime(i.sign.kind)){i.active=false;i.retired=true;continue;}
            // End markers are events; keep their badge briefly, then remove it.
            bool end=i.sign.kind==SignKind::EndAll || i.sign.kind==SignKind::EndSpeed || i.sign.kind==SignKind::EndPassing || i.sign.kind==SignKind::EndPriority;
            if((end || i.sign.kind==SignKind::Radar) && time-i.confirmed>=lifetime(i.sign.kind)){i.active=false;i.retired=true;}
        }
        if(immediateRailwayPassed)passedRailway(time);
        items.erase(std::remove_if(items.begin(),items.end(),[&](const auto& i){
            return !i.active && time-i.seen>5000;
        }),items.end());
    }
    vector<Sign> visible(int64_t time)const{
        vector<Sign> out;
        if(rememberedSpeed.kind==SignKind::Speed)out.push_back(rememberedSpeed);
        if(rememberedPassing.kind==SignKind::NoPassing && !passingSuppressed)out.push_back(rememberedPassing);
        for(auto& i:items)if(i.active && i.sign.kind!=SignKind::Speed){
            if(i.sign.kind==SignKind::NoPassing && passingSuppressed)continue;
            bool dup=false;for(auto& s:out)if(s.kind==i.sign.kind && s.value==i.sign.value)dup=true;
            // Do not present an indefinitely old remembered speed as a fresh observation.
            if(time-i.seen>180000)continue;
            if(!dup)out.push_back(i.sign);
        }
        if(markingRestriction && std::none_of(out.begin(),out.end(),[](auto& s){return s.kind==SignKind::NoPassing;})){
            Sign paint;paint.kind=SignKind::NoPassing;paint.label=-2;out.push_back(paint);
        }
        out.erase(std::remove_if(out.begin(),out.end(),[&](const Sign& s){return !(displayMask&(1u<<int(s.kind)));}),out.end());
        std::stable_sort(out.begin(),out.end(),[](const auto& a,const auto& b){return int(a.kind)<int(b.kind);});
        if(out.size()>7)out.resize(7);
        return out;
    }
};
class SignIcons {
    static void polygon(cv::Mat& im,const vector<Point>& pts,const cv::Scalar& color) {
        vector<cv::Point> p;for(auto v:pts)p.push_back({cvRound(v.x),cvRound(v.y)});
        cv::fillConvexPoly(im,p,color,cv::LINE_AA);
    }
    static void car(cv::Mat& im,int x,int y,int w,int h,cv::Scalar color) {
        cv::rectangle(im,{x+w/5,y,w*3/5,h/2},color,cv::FILLED);
        cv::rectangle(im,{x,y+h/3,w,h*2/3},color,cv::FILLED);
        cv::rectangle(im,{x+w/4,y+h/8,w/2,h/4},cv::Scalar(245,245,245,255),cv::FILLED);
    }
public:
    static cv::Mat icon(const Sign& s,int size){
        cv::Mat im(size,size,CV_8UC4,cv::Scalar(0,0,0,0));
        cv::Scalar red(244,35,48,255),white(250,250,247,255),black(18,23,26,255),gray(135,140,145,255);
        int c=size/2,r=size*46/100,t=std::max(2,size/12);auto k=s.kind;
        bool end=k==SignKind::EndSpeed || k==SignKind::EndPassing || k==SignKind::EndAll || k==SignKind::EndPriority;
        if(k==SignKind::Priority || k==SignKind::EndPriority) {
            polygon(im,{{float(c),2},{float(size-2),float(c)},{float(c),float(size-2)},{2,float(c)}},white);
            polygon(im,{{float(c),float(t+3)},{float(size-t-3),float(c)},{float(c),float(size-t-3)},{float(t+3),float(c)}},cv::Scalar(255,214,44,255));
        } else if(k==SignKind::Yield) {
            polygon(im,{{2,5},{float(size-2),5},{float(c),float(size-3)}},red);
            polygon(im,{{float(t+3),float(t+5)},{float(size-t-3),float(t+5)},{float(c),float(size-t-6)}},white);
        } else if(k==SignKind::Stop){
            vector<Point> p;for(int n=0;n<8;n++){float a=(22.5f+n*45)*float(CV_PI)/180;p.push_back({c+r*std::cos(a),c+r*std::sin(a)});}
            polygon(im,p,white);for(auto& v:p)v=Point(c,c)+(v-Point(c,c))*.88f;polygon(im,p,red);
            double f=size/112.;int base;auto z=cv::getTextSize("STOP",cv::FONT_HERSHEY_DUPLEX,f,1,&base);
            cv::putText(im,"STOP",{(size-z.width)/2,(size+z.height)/2},cv::FONT_HERSHEY_DUPLEX,f,white,std::max(1,size/45),cv::LINE_AA);
        } else if(k==SignKind::Radar){
            cv::rectangle(im,{3,3,size-6,size-6},cv::Scalar(22,111,225,255),cv::FILLED);
            cv::rectangle(im,{t,t,size-2*t,size-2*t},white,cv::FILLED);
            car(im,size*48/100,size*51/100,size*31/100,size*24/100,black);
            for(int j=0;j<3;j++)cv::ellipse(im,{size/4,size*52/100},{size*(12+j*8)/100,size*(16+j*8)/100},0,-65,65,black,std::max(1,size/35),cv::LINE_AA);
        } else if(k==SignKind::CurveLeft || k==SignKind::CurveRight){
            cv::rectangle(im,{2,2,size-4,size-4},white,cv::FILLED);
            float direction=k==SignKind::CurveRight?1.f:-1.f;
            vector<Point> arrow={{-.29f,-.35f},{-.03f,-.35f},{.30f,0},{-.03f,.35f},{-.29f,.35f},{.04f,0}};
            for(auto& p:arrow)p=Point(c+p.x*size*direction,c+p.y*size);
            polygon(im,arrow,red);
        } else if(k==SignKind::Pedestrian || k==SignKind::Railway || k==SignKind::Crossing){
            if(k==SignKind::Crossing) {
                cv::rectangle(im,{3,3,size-6,size-6},cv::Scalar(22,111,225,255),cv::FILLED);
                polygon(im,{{float(c),float(size*.15)},{float(size*.88),float(size*.85)},{float(size*.12),float(size*.85)}},white);
            } else {
                polygon(im,{{float(c),2},{float(size-2),float(size-5)},{2,float(size-5)}},red);
                polygon(im,{{float(c),float(t+7)},{float(size-t-6),float(size-t-5)},{float(t+6),float(size-t-5)}},white);
            }
            if(k==SignKind::Railway) {
                cv::rectangle(im,{size*35/100,size*51/100,size*33/100,size*17/100},black,cv::FILLED);
                cv::rectangle(im,{size*38/100,size*42/100,size*13/100,size*14/100},black,cv::FILLED);
                cv::circle(im,{size*40/100,size*72/100},size/18,black,cv::FILLED);
                cv::circle(im,{size*63/100,size*72/100},size/18,black,cv::FILLED);
                cv::line(im,{size*28/100,size*80/100},{size*75/100,size*80/100},black,2,cv::LINE_AA);
            } else {
                int thick=std::max(2,size/22);
                cv::circle(im,{size*52/100,size*41/100},size/20,black,cv::FILLED,cv::LINE_AA);
                for(auto seg:vector<std::array<float,4>>{{.51f,.48f,.47f,.63f},{.48f,.61f,.34f,.78f},{.48f,.62f,.62f,.78f},{.49f,.5f,.38f,.58f},{.49f,.5f,.62f,.58f}})
                    cv::line(im,{cvRound(seg[0]*size),cvRound(seg[1]*size)},{cvRound(seg[2]*size),cvRound(seg[3]*size)},black,thick,cv::LINE_AA);
            }
        } else {
            cv::circle(im,{c,c},r,end?gray:red,cv::FILLED,cv::LINE_AA);
            cv::circle(im,{c,c},r-t,white,cv::FILLED,cv::LINE_AA);
            if(k==SignKind::Speed || k==SignKind::EndSpeed){
                std::string text=std::to_string(s.value);double f=size/(text.size()>2?87.:72.);
                int base;auto z=cv::getTextSize(text,cv::FONT_HERSHEY_DUPLEX,f,2,&base);
                cv::putText(im,text,{(size-z.width)/2,(size+z.height)/2},cv::FONT_HERSHEY_DUPLEX,f,black,std::max(2,size/28),cv::LINE_AA);
            }
            if(k==SignKind::NoPassing || k==SignKind::EndPassing){
                car(im,size*24/100,size*37/100,size*22/100,size*31/100,end?gray:red);
                car(im,size*55/100,size*37/100,size*22/100,size*31/100,end?gray:black);
            }
        }
        if(end)for(int n=-1;n<=1;n++)
            cv::line(im,{size/5+n*size/11,size*4/5},{size*4/5+n*size/11,size/5},black,std::max(2,size/24),cv::LINE_AA);
        return im;
    }
    static void paint(cv::Mat& rgba,const vector<Sign>& signs){
        if(signs.empty())return;
        int size=std::clamp(cvRound(rgba.rows*.10),38,96),gap=std::max(6,size/9);
        if(int(signs.size())*(size+gap)>rgba.cols*.84)size=int(rgba.cols*.84/signs.size())-gap;
        if(size<12)return;
        int x=(rgba.cols-int(signs.size())*(size+gap)+gap)/2,y=std::max(5,cvRound(rgba.rows*.105));
        for(auto& sign:signs) {
            auto im=icon(sign,size);
            for(int row=0;row<size && y+row<rgba.rows;row++){
                auto* src=im.ptr<cv::Vec4b>(row);auto* dst=rgba.ptr<cv::Vec4b>(y+row)+x;
                for(int col=0;col<size && x+col<rgba.cols;col++)if(src[col][3]){
                    float a=src[col][3]/255.f;
                    for(int c=0;c<3;c++)dst[col][c]=cv::saturate_cast<uchar>(dst[col][c]*(1-a)+src[col][c]*a);
                }
            }
            x+=size+gap;
        }
    }
};
}
