#pragma once
// Minimal matrix views over contiguous OpenCV arrays. No tracker in this offline scanner.
#include <algorithm>
#include <array>
#include <cmath>
#include <cstdint>
#include <vector>
using uchar=unsigned char;
inline int cvRound(float x){return int(std::nearbyint(x));}
namespace cv {
using Vec4b=std::array<uchar,4>;
struct Mat {
    int rows,cols,channels;
    const uchar* base;
    template<class T=uchar> const T* ptr(int row)const{
        return reinterpret_cast<const T*>(base+row*cols*channels);
    }
};
}
namespace rv {
using std::vector;
struct Point {
    float x,y;
    Point(float a=0,float b=0):x(a),y(b){}
};
struct Track {
    bool visible=false;
    struct {bool contains(Point)const{return false;}} box;
};
}
