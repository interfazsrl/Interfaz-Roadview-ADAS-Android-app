package com.interfaz.roadview;

import android.content.Context;
import android.media.*;
import android.net.Uri;
import android.os.Handler;
import android.os.SystemClock;
import android.util.Log;
import java.nio.ByteBuffer;

// Video-only decode. The original presentation clock drives optical flow.
final class ClipSource implements Source {
    private final Context context;
    private final Uri uri;
    private final Handler loop;
    private final Sink sink;
    private final MediaCodec.BufferInfo info=new MediaCodec.BufferInfo();
    private final Runnable step=this::pump;
    private MediaFormat format;
    private MediaExtractor extractor;
    private MediaCodec decoder;
    private long duration,position,startClock=-1,seekUs=-1,lastShownUs=-1,lastUpdate=-1000;
    private int rotation,held=-1;
    private boolean closed,paused,inputDone,finished,showAfterSeek;
    private boolean scrubResume,holdResume,scrubbing;
    private int holdDirection;
    private float rate=1f;
    private long holdClock,holdPosition;
    private final Runnable reverse=()->{
        if(closed || holdDirection>=0)return;
        seek(Math.max(0,holdPosition-(SystemClock.elapsedRealtime()-holdClock)*6));
    };
    ClipSource(Context c,Uri uri, Handler loop, Sink sink,long start,boolean paused) {
        this.context=c;this.uri=uri;this.loop=loop;this.sink=sink;
        this.position=start;this.paused=paused;
    }
    @Override public void start() throws Exception {
        extractor=new MediaExtractor();
        extractor.setDataSource(context,uri,null);
        format=null;
        for(int i=0;i<extractor.getTrackCount();i++){
            MediaFormat f=extractor.getTrackFormat(i);
            if(f.getString(MediaFormat.KEY_MIME).startsWith("video/")){
                format=f;extractor.selectTrack(i);break;
            }
        }
        if(format==null)throw new IllegalArgumentException("No video track");
        rotation=format.getInteger(MediaFormat.KEY_ROTATION,0);
        format.setInteger(MediaFormat.KEY_ROTATION,0);
        duration=format.getLong(MediaFormat.KEY_DURATION,0L)/1000;
        format.setInteger(MediaFormat.KEY_COLOR_FORMAT,MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible);
        if(position>0) {
            seekUs=position*1000;
            extractor.seekTo(seekUs,MediaExtractor.SEEK_TO_PREVIOUS_SYNC);
        }
        String mime=format.getString(MediaFormat.KEY_MIME);
        // The emulator's virtual AVC codec crosses the host boundary for every
        // frame. Prefer the AOSP decoder there. Phones use the platform codec.
        if(android.os.Build.HARDWARE.startsWith("ranchu") && "video/avc".equals(mime)) {
            try{decoder=MediaCodec.createByCodecName("c2.android.avc.decoder");}
            catch(Exception unavailable){decoder=MediaCodec.createDecoderByType(mime);}
        } else decoder=MediaCodec.createDecoderByType(mime);
        Log.i("RoadView","Video codec "+decoder.getName());
        decoder.configure(format,null,null,0);
        decoder.start();
        showAfterSeek=true;
        publishProgress();
        loop.post(step);
    }
    boolean freeze(){
        if(closed || paused || finished)return false;
        toggle();return true;
    }
    void beginScrub(){endHold();scrubResume=!paused && !finished;scrubbing=true;setPaused(true);}
    void endScrub(long target){scrubbing=false;paused=!scrubResume;scrubResume=false;seek(target);}
    void seekBy(long delta){seek(position+delta);}
    private void setPaused(boolean value){
        paused=value;loop.removeCallbacks(step);startClock=-1;
        if(!paused || showAfterSeek)loop.post(step);
        publishProgress();
    }
    void beginHold(int direction){
        if(closed || holdDirection!=0)return;
        holdResume=!paused;holdDirection=direction;
        holdPosition=position;holdClock=SystemClock.elapsedRealtime();
        if(direction<0){setPaused(true);loop.post(reverse);}
        else {rate=4f;setPaused(false);}
    }
    void endHold(){
        if(holdDirection==0)return;
        holdDirection=0;rate=1f;loop.removeCallbacks(reverse);
        setPaused(!holdResume || finished);
    }
    void toggle(){
        if(closed)return;
        if(finished){paused=false;seek(0);return;}
        paused=!paused;
        loop.removeCallbacks(step);
        if(!paused){startClock=-1;loop.post(step);}
        publishProgress();
    }
    void seek(long target) {
        if(closed)return;
        try {
            loop.removeCallbacks(step);
            // A flush before the first output can discard H.264 codec data.
            if(lastShownUs<0){
                decoder.stop();decoder.configure(format,null,null,0);decoder.start();
            } else decoder.flush();
            held=-1;
            position=duration>0?Math.max(0,Math.min(duration-100,target)):Math.max(0,target);
            seekUs=position*1000;
            extractor.seekTo(seekUs,MediaExtractor.SEEK_TO_PREVIOUS_SYNC);
            finished=inputDone=false;
            showAfterSeek=true;
            startClock=lastShownUs=-1;
            lastUpdate=-1000;
            sink.reset();
            publishProgress();
            loop.post(step);
        } catch(Exception e){failed(e);}
    }
    private void feed() {
        for(int k=0;k<4 && !inputDone;k++) {
            int index=decoder.dequeueInputBuffer(0);
            if(index<0)break;
            ByteBuffer buf=decoder.getInputBuffer(index);
            buf.clear();
            int length=extractor.readSampleData(buf,0);
            if(length<0) {
                decoder.queueInputBuffer(index,0,0,0,MediaCodec.BUFFER_FLAG_END_OF_STREAM);
                inputDone=true;
            } else {
                decoder.queueInputBuffer(index,0,length,extractor.getSampleTime(),0);
                extractor.advance();
            }
        }
    }
    private void pump(){
        if(closed || (paused && !showAfterSeek))return;
        try {
            feed();
            if(held<0)held=decoder.dequeueOutputBuffer(info,2000);
            if(held<0){loop.postDelayed(step,2);return;}
            long pts=info.presentationTimeUs;
            long now=SystemClock.elapsedRealtime();
            boolean eos=(info.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM)!=0;
            if(info.size>0 && pts>=seekUs && (lastShownUs<0 || pts-lastShownUs>=29000)) {
                if(startClock<0)startClock=now-(long)(pts/1000/rate);
                long wait=startClock+(long)(pts/1000/rate)-now;
                if(wait>1){loop.postDelayed(step,Math.min(wait,40));return;}
                if(wait>=-65 || showAfterSeek || eos || pts-lastShownUs>130000) {
                    if(wait<-130)startClock=now-(long)(pts/1000/rate);
                    try(Image image=decoder.getOutputImage(held)){
                        if(image==null)throw new IllegalStateException("Decoder did not supply YUV");
                        sink.frame(image,rotation,pts/1000);
                    }
                    position=pts/1000;
                    lastShownUs=pts;
                    showAfterSeek=false;
                    if(holdDirection<0){loop.removeCallbacks(reverse);loop.postDelayed(reverse,160);}
                    if(now-lastUpdate>=220 || paused){
                        publishProgress();
                        lastUpdate=now;
                    }
                }
            }
            decoder.releaseOutputBuffer(held,false); held=-1;
            if(eos){
                finished=paused=true;
                publishProgress();
            } else if(!paused || showAfterSeek)loop.post(step);
        } catch(Exception e){failed(e);}
    }
    private void failed(Exception e) {
        Log.e("RoadView","Video",e);
        close();sink.status("Cannot read this video. Try an H.264 MP4.");
    }
    private void publishProgress(){
        // A temporary hold/scrub must not overwrite saved playback state when
        // a source is closed or the activity goes into the background mid-gesture.
        sink.progress(position,duration,finished || (holdDirection!=0?!holdResume:scrubbing?!scrubResume:paused));
    }
    @Override public void close(){
        if(closed)return;
        closed=true;
        loop.removeCallbacks(step);
        loop.removeCallbacks(reverse);
        if(decoder!=null)decoder.release();
        if(extractor!=null)extractor.release();
    }
}
