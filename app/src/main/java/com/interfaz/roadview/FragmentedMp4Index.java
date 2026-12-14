package com.interfaz.roadview;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/** Supplies a virtual sidx for local fragmented MP4s without rewriting video data.
 * Android's MP4 extractor otherwise seeks these files back to the first moof.
 * Only metadata is scanned. Absolute tfhd offsets are relocated in the read view.
 */
final class FragmentedMp4Index {
    interface Reader { long length() throws IOException; void read(long at,byte[] out,int offset,int size)throws IOException; }
    private static final int MAX_BOX=16*1024*1024;
    final long insertion,sourceEnd,durationUs;
    final byte[] sidx;
    final int segments;
    private final TreeMap<Long,byte[]> patches;
    private FragmentedMp4Index(long at,long end,long duration,byte[] index,TreeMap<Long,byte[]> patches,int count){
        insertion=at;sourceEnd=end;durationUs=duration;sidx=index;this.patches=patches;segments=count;
    }
    private static long u32(byte[] b,int at)throws IOException{
        need(b,at,4);return ((long)(b[at]&255)<<24)|((long)(b[at+1]&255)<<16)|((b[at+2]&255)<<8)|(b[at+3]&255);
    }
    private static long u64(byte[] b,int at)throws IOException{
        long hi=u32(b,at);if(hi>0x7fffffffL)throw new IOException("MP4 offset exceeds signed range");
        return (hi<<32)|u32(b,at+4);
    }
    private static void need(byte[] b,int at,int n)throws IOException{if(at<0||n<0||at>b.length-n)throw new IOException("Incomplete MP4 metadata");}
    private static int type(String s){return (s.charAt(0)<<24)|(s.charAt(1)<<16)|(s.charAt(2)<<8)|s.charAt(3);}
    private static final class Box {
        final int type,start,data,end;
        Box(int t,int s,int d,int e){type=t;start=s;data=d;end=e;}
    }
    private static List<Box> boxes(byte[] b,int from,int end)throws IOException{
        List<Box> list=new ArrayList<>();
        for(int p=from;p<end;){
            need(b,p,8);long size=u32(b,p);int header=8;
            if(size==1){size=u64(b,p+8);header=16;}
            if(size==0)size=end-p;
            if(size<header||size>end-p)throw new IOException("Invalid MP4 box size");
            list.add(new Box((int)u32(b,p+4),p,p+header,p+(int)size));p+=(int)size;
        }
        return list;
    }
    private static Box child(byte[] b,Box parent,String name)throws IOException{
        for(Box x:boxes(b,parent.data,parent.end))if(x.type==type(name))return x;
        throw new IOException("Missing MP4 "+name);
    }
    private static final class Segment {
        long offset,time,end;Segment(long o,long t,long e){offset=o;time=t;end=e;}
    }
    static FragmentedMp4Index build(Reader source)throws IOException{
        long length=source.length(),first=-1,end=length,track=-1,scale=0,defaultDuration=0,defaultFlags=0;
        long mdhdDurationOffset=-1;int mdhdVersion=0;
        List<Segment> list=new ArrayList<>();TreeMap<Long,Long> absolute=new TreeMap<>();
        byte[] head=new byte[16];boolean sawMoov=false;
        int visited=0;
        for(long at=0;at<length;){
            if(++visited>200000)throw new IOException("Too many MP4 boxes");
            if(length-at<8)throw new IOException("Incomplete MP4 header");
            source.read(at,head,0,(int)Math.min(16,length-at));long size=u32(head,0);int header=8,t=(int)u32(head,4);
            if(size==1){if(length-at<16)throw new IOException("Incomplete extended MP4 header");size=u64(head,8);header=16;}
            if(size==0)size=length-at;
            if(size<header||size>length-at)throw new IOException("Truncated MP4");
            // Ordinary indexed MP4 and an existing sidx keep the platform path.
            if(t==type("sidx") || (t==type("mdat") && first<0))return null;
            if(at==0 && t!=type("ftyp"))return null;
            if(t==type("moov")){
                if(sawMoov||size>MAX_BOX)throw new IOException("Unsupported MP4 movie metadata");sawMoov=true;
                byte[] b=new byte[(int)size];source.read(at,b,0,b.length);Box moov=new Box(t,0,header,b.length);
                boolean fragmented=false;
                for(Box x:boxes(b,header,b.length)){
                    if(x.type==type("mvex"))fragmented=true;
                    if(x.type!=type("trak"))continue;
                    Box mdia=child(b,x,"mdia"),hdlr=child(b,mdia,"hdlr");
                    if(u32(b,hdlr.data+8)!=type("vide"))continue;
                    if(track>=0)throw new IOException("Multiple video tracks are not indexed");
                    Box tkhd=child(b,x,"tkhd"),mdhd=child(b,mdia,"mdhd");
                    track=u32(b,tkhd.data+(b[tkhd.data]==1?20:12));
                    mdhdVersion=b[mdhd.data];scale=u32(b,mdhd.data+(mdhdVersion==1?20:12));
                    mdhdDurationOffset=at+mdhd.data+(mdhdVersion==1?24:16);
                }
                if(!fragmented)return null;
                if(track<0||scale==0)throw new IOException("No video time base");
                Box mvex=child(b,moov,"mvex");
                for(Box x:boxes(b,mvex.data,mvex.end))if(x.type==type("trex") && u32(b,x.data+4)==track){
                    defaultDuration=u32(b,x.data+12);defaultFlags=u32(b,x.data+20);
                }
            }else if(t==type("moof")){
                if(!sawMoov||size>MAX_BOX)throw new IOException("Unsupported fragment metadata");
                if(first<0)first=at;
                byte[] b=new byte[(int)size];source.read(at,b,0,b.length);
                for(Box traf:boxes(b,header,b.length))if(traf.type==type("traf")){
                    Box tfhd=child(b,traf,"tfhd");int p=tfhd.data,flags=(int)u32(b,p)&0xffffff;
                    long id=u32(b,p+4),dur=defaultDuration,sampleFlags=defaultFlags;p+=8;
                    if((flags&1)!=0){absolute.put(at+p,u64(b,p));p+=8;}
                    if((flags&2)!=0)p+=4;
                    if((flags&8)!=0){dur=u32(b,p);p+=4;}
                    if((flags&16)!=0)p+=4;
                    if((flags&32)!=0)sampleFlags=u32(b,p);
                    if(id!=track)continue;
                    Box tfdt=child(b,traf,"tfdt");long time=b[tfdt.data]==1?u64(b,tfdt.data+4):u32(b,tfdt.data+4),span=0;
                    boolean firstSample=true,sync=false;
                    for(Box trun:boxes(b,traf.data,traf.end))if(trun.type==type("trun")){
                        int tf=(int)u32(b,trun.data)&0xffffff;long count=u32(b,trun.data+4);p=trun.data+8;
                        if(count>1000000)throw new IOException("Too many fragment samples");
                        if((tf&1)!=0)p+=4;
                        long firstFlags=sampleFlags;if((tf&4)!=0){firstFlags=u32(b,p);p+=4;}
                        for(int i=0;i<count;i++){
                            long sampleDuration=dur,fl=i==0?firstFlags:sampleFlags;
                            if((tf&0x100)!=0){sampleDuration=u32(b,p);p+=4;}
                            if((tf&0x200)!=0)p+=4;
                            if((tf&0x400)!=0){fl=u32(b,p);p+=4;}
                            if((tf&0x800)!=0)p+=4;
                            if(p>trun.end||sampleDuration==0)throw new IOException("Invalid fragment sample timing");
                            if(firstSample){sync=(fl&0x10000)==0;firstSample=false;}
                            span+=sampleDuration;
                        }
                    }
                    if(span==0)continue;
                    if(list.isEmpty() && (time!=0||!sync||at!=first))throw new IOException("Unsupported fragment origin");
                    if(!list.isEmpty() && time!=list.get(list.size()-1).end)throw new IOException("Discontinuous fragment timeline");
                    if(sync){if(list.size()==65535)throw new IOException("Too many seek segments");list.add(new Segment(at,time,time+span));}
                    else list.get(list.size()-1).end=time+span;
                }
            }else if(t==type("mfra")){end=at;break;}
            at+=size;
        }
        if(first<0||list.isEmpty())return null;
        long ticks=list.get(list.size()-1).end;
        ByteBuffer index=ByteBuffer.allocate(32+12*list.size());
        index.putInt(index.capacity()).putInt(type("sidx")).putInt(0).putInt((int)track).putInt((int)scale);
        index.putInt(0).putInt(0).putShort((short)0).putShort((short)list.size());
        for(int i=0;i<list.size();i++){
            Segment s=list.get(i);long bytes=(i+1<list.size()?list.get(i+1).offset:end)-s.offset;
            long delta=s.end-s.time;
            if(bytes<=0||bytes>0x7fffffffL||delta>0xffffffffL)throw new IOException("Seek segment exceeds MP4 limits");
            index.putInt((int)bytes).putInt((int)delta).putInt(0x90000000);
        }
        TreeMap<Long,byte[]> patches=new TreeMap<>();
        for(Map.Entry<Long,Long> e:absolute.entrySet()){
            if(e.getValue()<first||e.getValue()>=end)throw new IOException("Unsupported absolute fragment base");
            patches.put(e.getKey(),ByteBuffer.allocate(8).putLong(e.getValue()+index.capacity()).array());
        }
        if(mdhdVersion==1)patches.put(mdhdDurationOffset,ByteBuffer.allocate(8).putLong(ticks).array());
        else if(ticks<=0xffffffffL)patches.put(mdhdDurationOffset,ByteBuffer.allocate(4).putInt((int)ticks).array());
        return new FragmentedMp4Index(first,end,ticks*1000000L/scale,index.array(),patches,list.size());
    }
    int read(Reader source,long position,byte[] out,int offset,int size)throws IOException{
        if(size==0)return 0;
        long length=sourceEnd+sidx.length;if(position>=length)return -1;
        if(position<0||offset<0||size<0||offset>out.length-size)throw new IOException("Invalid read range");
        int count=(int)Math.min(size,length-position),copied=0;
        while(copied<count){
            long p=position+copied;int n;
            if(p>=insertion && p<insertion+sidx.length){
                n=Math.min(count-copied,(int)(insertion+sidx.length-p));
                System.arraycopy(sidx,(int)(p-insertion),out,offset+copied,n);
            }else{
                long original=p<insertion?p:p-sidx.length;
                n=(int)Math.min(count-copied,p<insertion?insertion-p:length-p);
                source.read(original,out,offset+copied,n);
                Map.Entry<Long,byte[]> patch=patches.floorEntry(original);
                if(patch==null||patch.getKey()+patch.getValue().length<=original)patch=patches.ceilingEntry(original);
                while(patch!=null && patch.getKey()<original+n){
                    long from=Math.max(original,patch.getKey()),to=Math.min(original+n,patch.getKey()+patch.getValue().length);
                    System.arraycopy(patch.getValue(),(int)(from-patch.getKey()),out,offset+copied+(int)(from-original),(int)(to-from));
                    patch=patches.higherEntry(patch.getKey());
                }
            }
            copied+=n;
        }
        return count;
    }
}
