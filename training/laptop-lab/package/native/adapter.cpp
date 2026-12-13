#define ROADVIEW_LANE_SAMPLES
#include "curve.h"
#if defined(_WIN32)
#define API extern "C" __declspec(dllexport)
#else
#define API extern "C" __attribute__((visibility("default")))
#endif
API int extract_rv(int w,int h,const uchar* gray,const uchar* rgba,
                   float* out,int capacity,float* paths,int* crosswalk){
    if(!gray||!rgba||!out||!paths||!crosswalk||w!=640||h!=360||capacity<1) return -1;
    try {
        rv::PaintPaths p;
        p.observe(cv::Mat{h,w,1,gray},cv::Mat{h,w,4,rgba},{});
        *crosswalk=int(p.crosswalk);
        int n=0;
        p.forTraining([&](int side,float x,float y,float width,const auto& v){
            if(n<capacity){
                float* row=out+n*14;
                row[0]=float(side);row[1]=x;row[2]=y;row[3]=width;
                std::copy(v.begin(),v.end(),row+4);
            }
            ++n;
        });
        if(n>capacity)return -2;
        if(!p.crosswalk && n<6500){
            for(int side:{-1,1}){
                const auto lanes=p.find(side,rv::LaneHistory{});
                int c=side<0?0:6;
                for(auto& path:lanes){
                    for(int y=0;y<h;y++)if(path.insideStroke(float(y)))paths[c*h+y]=path.at(float(y));
                    if(++c%6==0)break;
                }
            }
        }
        return n;
    } catch(...){return -3;}
}
#include "adapter_gpu.inc"
