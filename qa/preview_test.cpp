#include "preview.h"
#include <opencv2/imgproc.hpp>
#include <cassert>
#include <cstdio>

int main(){
    using namespace rv;
    CameraHealth health;
    cv::Mat yuv=cv::Mat::zeros(720*3/2,1280,CV_8UC1),frame;
    cv::cvtColor(yuv,frame,cv::COLOR_YUV2RGBA_I420);
    assert(health.inspect(frame)==CameraHealth::Invalid);
    yuv.rowRange(720,yuv.rows).setTo(128);
    cv::cvtColor(yuv,frame,cv::COLOR_YUV2RGBA_I420);
    assert(health.inspect(frame)==1); // neutral black
    assert(health.inspect(frame)==CameraHealth::Duplicate);
    frame.setTo(cv::Scalar(28,114,42,255)); // foliage
    assert(health.inspect(frame)==1);
    frame.setTo(cv::Scalar(0,255,0,255));
    assert(health.inspect(frame)==CameraHealth::Invalid);
    cv::Rect valid(4,2,1274,620);
    frame(valid).setTo(cv::Scalar(122,99,51,255));
    assert(health.inspect(frame)==1 && frame.size()==valid.size());
    assert(health.inspect(frame)==CameraHealth::Duplicate);
    frame.setTo(cv::Scalar(123,99,51,255));
    assert(health.inspect(frame)==1);
    frame.rowRange(400,frame.rows).setTo(cv::Scalar(0,154,0,255));
    assert(health.inspect(frame)==CameraHealth::Invalid);
    assert(visiblePreview({1280,720},16.f/9)==cv::Rect(0,0,1280,720));
    assert(visiblePreview({1280,720},20.f/9)==cv::Rect(0,72,1280,576));
    assert(visiblePreview({1280,720},4.f/3)==cv::Rect(160,0,960,720));
    assert(visiblePreview({720,1280},2.f)==cv::Rect(0,460,720,360));
    std::puts("Preview color, padding, duplicate and center-crop checks passed");
}
