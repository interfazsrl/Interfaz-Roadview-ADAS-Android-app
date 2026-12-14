#pragma once
#include "curve.h"

namespace rv {
// Project a luminous ribbon onto the measured road path. The transparent
// panels stand upright and share the ribbon's perspective and occlusion.
class LaneDisplay {
    static float unit(float x){return std::clamp(x,0.f,1.f);}
    static void blend(cv::Vec4b& px,const cv::Vec3b& tint,float opacity){
        int alpha=cvRound(unit(opacity)*256);
        for(int k=0;k<3;++k)px[k]=(px[k]*(256-alpha)+tint[k]*alpha+128)>>8;
    }

    struct PanelFoot {float x,y,height,depth;};

    static void panel(cv::Mat& out,const PanelFoot& a,const PanelFoot& b,
                      const vector<Track>& tracks,float sx,float sy,float warning,float proximity){
        float width=std::abs(b.x-a.x);
        if(width<2)return;
        int left=std::max(0,cvCeil(std::min(a.x,b.x)));
        int right=std::min(out.cols-1,cvFloor(std::max(a.x,b.x)));
        float stroke=std::max(1.f,.0024f*out.cols*a.depth);
        // Shade each column only inside the panel, including a fine white rim.
        for(int x=left;x<=right;++x){
            float t=(x-a.x)/(b.x-a.x);
            float floor=a.y+t*(b.y-a.y),height=a.height+t*(b.height-a.height);
            float top=floor-height,depth=a.depth+t*(b.depth-a.depth);
            float across=std::min(t,1-t)*width;
            float upright=unit(stroke+.5f-across);
            float tilt=std::abs(b.y-a.y)/width;
            float rim=stroke*std::sqrt(1+tilt*tilt);
            int start=std::max(0,cvCeil(top)),end=std::min(out.rows-1,cvFloor(floor));
            for(int y=start;y<=end;++y){
                if(!tracks.empty() && occluded(x/sx,cvRound(y/sy),tracks))continue;
                float z=(y-top)/height;
                float edge=std::max(upright,unit(rim+.5f-std::min(y-top,floor-y)));
                float strength=warning>=0?depth*warning*(.55f+.45f*edge):
                    depth*(.105f+edge*(.23f+.62f*z*z));
                cv::Vec3b tint(255,255,255);
                if(proximity>=0 && warning<0){
                    float p=unit(proximity);
                    tint=cv::Vec3b(cvRound(30+225*std::min(1.f,p*2)),cvRound(225-193*std::max(0.f,p*2-1)),31);
                    strength=depth*(.18f+edge*.65f);
                }
                if(warning>=0)tint=cv::Vec3b(255,32,31);
                blend(out.at<cv::Vec4b>(y,x),tint,strength);
            }
        }
    }

public:
    static void coupleTips(LaneCurve& left,LaneCurve& right,int h,float horizon){
        float top=std::max({left.top,right.top,horizon*h+2});
        float near=std::min(left.bottom,right.bottom),span=near-top;
        if(span<h*.12f)return;
        float anchor=top+.45f*span,base=top+.75f*span;
        float width=right.at(base)-left.at(base);
        if(width<12 || base<=horizon*h+4)return;
        auto originalLeft=left,originalRight=right;
        left.top=right.top=top;
        for(int side=0;side<2;side++){
            auto& line=side?right:left;
            vector<Point> knots;
            for(auto p:line.knots)if(p.y>anchor)knots.push_back(p);
            for(int j=8;j>=0;j--){
                float y=top+(anchor-top)*j/8.f;
                float a=originalLeft.at(y),b=originalRight.at(y),mid=(a+b)*.5f;
                float projected=width*(y-horizon*h)/(base-horizon*h);
                float weight=.85f*(anchor-y)/(anchor-top);
                float gap=(b-a)*(1-weight)+projected*weight;
                if(gap<2)return;
                knots.push_back({mid+(side?.5f:-.5f)*gap,y});
            }
            line.knots=std::move(knots);
        }
    }
    static void draw(cv::Mat& out,const LaneCurve& p,const vector<Track>& tracks,
                     int w,int h,int sign,float limit,LaneCurve::Style style,float clearance=-1.f,float horizon=.48f,float warning=-1.f,float proximity=-1.f){
        float sx=float(out.cols)/w,sy=float(out.rows)/h;
        horizon=std::clamp(horizon,.2f,.72f);
        float top=std::max({p.top,limit,horizon*h+2});
        if(p.bottom<=top+1)return;
        // Carry a tangent only across the small blind strip below the scan.
        float bottom=p.bottom>.94f*h?h-1.f:p.bottom;
        if(p.curb && sign*(p.at(p.bottom)/w-.5f)>.40f)
            bottom=std::min(h-1.f,p.bottom+.05f*h);
        float radius=std::clamp((p.bottom-top)*.09f,2.f,.024f*h);
        auto center=[&](float y){
            float lo=std::max(top,y-radius),hi=std::min(p.bottom,y+radius);
            if(y>p.bottom){
                float m=std::max(top,p.bottom-.044f*h);
                return p.at(p.bottom)+(y-p.bottom)*(p.at(p.bottom)-p.at(m))/(p.bottom-m);
            }
            float mid=p.at(y);
            float d=std::min(y-lo,hi-y);
            return .5f*mid+.25f*(p.at(y-d)+p.at(y+d));
        };
        auto depth=[&](float y){
            return unit((y-horizon*h)/((1-horizon)*h));
        };
        const bool dashed=style==LaneCurve::Dashed;
        const bool known=clearance>=0 || (clearance==-1.f && style!=LaneCurve::Unknown);
        cv::Vec3b rim=dashed?cv::Vec3b(11,218,23):cv::Vec3b(255,32,31);
        cv::Vec3b core=dashed?cv::Vec3b(153,255,73):cv::Vec3b(255,91,90);
        if(clearance>=0){
            float t=unit((clearance-.15f)/.8f);
            // Continuous red -> amber -> green, independent of paint style.
            cv::Vec3b a=t<.5f?cv::Vec3b(255,32,31):cv::Vec3b(255,220,18);
            cv::Vec3b b=t<.5f?cv::Vec3b(255,220,18):cv::Vec3b(11,218,23);
            float f=t<.5f?t*2:(t-.5f)*2;
            for(int k=0;k<3;k++){rim[k]=cvRound(a[k]+f*(b[k]-a[k]));core[k]=cvRound(rim[k]+.3f*(255-rim[k]));}
        }
        if(!known){rim={152,174,184};core={216,227,233};}
        if(warning>=0){rim={255,32,31};core={255,91,90};}
        float widthScale=std::clamp(.65f+.55f*p.slope,.84f,1.56f);
        auto halfWidth=[&](float f){
            return .9f+out.cols*(known?.033f:.008f)*f*widthScale;
        };
        int first=std::max(0,cvCeil(top*sy)),last=std::min(out.rows-1,cvFloor((bottom+1)*sy)-1);
        for(int y=first;y<=last;++y){
            float row=std::clamp(y/sy,top,bottom);
            float x=center(row)*sx,d=depth(row),half=halfWidth(d);
            if(!std::isfinite(x))continue;
            float opacity=unit((row-top)/(.028f*h))*(known?.97f:.72f);
            int left=std::max(0,cvFloor(x-half-1)),right=std::min(out.cols-1,cvCeil(x+half+1));
            auto pixels=out.ptr<cv::Vec4b>(y);
            for(int i=left;i<=right;++i){
                if(!tracks.empty() && occluded(i/sx,cvRound(row),tracks))continue;
                float diff=std::abs(i-x);
                float light=unit((1-diff/half)*3.9f)*unit(d*1.65f);
                cv::Vec3b tint;
                for(int k=0;k<3;++k)tint[k]=cvRound(rim[k]+light*(core[k]-rim[k]));
                blend(pixels[i],tint,opacity*unit(half+.5f-diff));
            }
        }
        if(!known && warning<0)return;
        auto foot=[&](float y){
            float d=depth(y);
            return PanelFoot{center(y)*sx-sign*.75f*halfWidth(d),y*sy,
                             std::max(2.f,.255f*out.rows*d),d};
        };
        // Use fixed rows so panels stay anchored as the detected tip changes.
        for(float near=h-1.f;near>top;){
            float stride=std::max(h*.022f,(near-horizon*h)*.191f);
            float a=near,b=near-stride*.88f;
            if(a<=bottom && b>=top && a-b>2 && depth(a)>.10f)panel(out,foot(a),foot(b),tracks,sx,sy,warning,proximity);
            near-=stride;
        }
    }
};
} // namespace rv

