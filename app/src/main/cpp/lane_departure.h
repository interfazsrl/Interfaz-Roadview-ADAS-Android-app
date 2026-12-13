#pragma once
#include <algorithm>
#include <cmath>
#include <cstdint>

namespace rv {
// A visual crossing of the calibrated camera reference, not a tire-position sensor.
class LaneDeparture {
    struct Side {
        int64_t seen=-1,inside=-1,outside=-1,began=-1;
        float previous=0;
        bool armed=false;
    };
    Side sides[2];
    static void disarm(Side& s){s.inside=s.outside=-1;s.armed=false;}
public:
    void reset(){sides[0]={};sides[1]={};}
    void observe(int side,bool measured,float distance,int64_t time){
        auto& s=sides[side];
        if(time<s.seen || (s.began>=0 && time<s.began))s={};
        if(!measured || !std::isfinite(distance)){
            s.outside=-1;
            if(s.seen>=0 && time-s.seen>250)disarm(s);
            return;
        }
        bool discontinuity=s.seen>=0 && (time-s.seen>250 || std::abs(distance-s.previous)>.09f);
        if(discontinuity)disarm(s);
        s.previous=distance;s.seen=time;
        if(discontinuity)return;
        if(distance>.02f){
            if(s.inside<0)s.inside=time;
            if(time-s.inside>=120)s.armed=true;
            s.outside=-1;
        }else{
            s.inside=-1;
            if(distance<=-.005f && s.armed){
                if(s.outside<0)s.outside=time;
                if(time-s.outside>=80 && (s.began<0 || time-s.began>=2000)){
                    s.began=time;s.armed=false;s.outside=-1;
                }
            }else s.outside=-1;
        }
    }
    float opacity(int side,int64_t time)const{
        auto began=sides[side].began;
        if(began<0 || time<began || time-began>=2000)return -1.f;
        // Same five smooth full-to-zero cycles/second as VirtualCockpit.
        return .5f*(1.f+std::cos(float((time-began)%200)*3.14159265358979323846f/100.f));
    }
};
}
