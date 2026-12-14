package com.interfaz.roadview;

import java.io.*;
import java.nio.ByteBuffer;
import java.util.Arrays;

/** Host regression: actual original fragmented fixture and an ordinary MP4. */
public final class FragmentedMp4IndexTest {
    static final class FileReader implements FragmentedMp4Index.Reader,AutoCloseable {
        final RandomAccessFile file;
        FileReader(String path)throws IOException{file=new RandomAccessFile(path,"r");}
        public long length()throws IOException{return file.length();}
        public void read(long at,byte[] out,int offset,int size)throws IOException{file.seek(at);file.readFully(out,offset,size);}
        public void close()throws IOException{file.close();}
    }
    static void require(boolean value,String what){if(!value)throw new AssertionError(what);}
    public static void main(String[] args)throws Exception{
        try(FileReader source=new FileReader(args[0])){
            long start=System.nanoTime();FragmentedMp4Index index=FragmentedMp4Index.build(source);
            require(index!=null,"fragment index exists");
            require(index.durationUs>3832000000L && index.durationUs<3834000000L,"full fixture duration");
            require(index.segments==750,"750 video random-access segments");
            require(index.sidx.length==32+750*12,"bounded index size");
            byte[] split=new byte[index.sidx.length+32],whole=new byte[split.length];
            long boundary=index.insertion-16;
            index.read(source,boundary,whole,0,whole.length);
            for(int p=0;p<split.length;p++)require(index.read(source,boundary+p,split,p,1)==1,"one-byte reads");
            require(Arrays.equals(split,whole),"reads straddling virtual index");
            ByteBuffer s=ByteBuffer.wrap(index.sidx);s.position(32);long original=index.insertion,virtual=original+index.sidx.length,sum=0;
            for(int i=0;i<index.segments;i++){
                long bytes=Integer.toUnsignedLong(s.getInt()),ticks=Integer.toUnsignedLong(s.getInt());int flags=s.getInt();
                require(flags==0x90000000,"random access flag");
                byte[] header=new byte[8];index.read(source,virtual,header,0,8);
                require(ByteBuffer.wrap(header).getInt(4)==0x6d6f6f66,"index points to moof");
                int moofSize=ByteBuffer.wrap(header).getInt(0);
                byte[] before=new byte[32],after=new byte[32];
                source.read(original+moofSize+8,before,0,32);index.read(source,virtual+moofSize+8,after,0,32);
                require(Arrays.equals(before,after),"video payload is unchanged");
                original+=bytes;virtual+=bytes;sum+=ticks;
            }
            require(original==index.sourceEnd,"segments cover original fragments");
            require(sum*1000000/15360==index.durationUs,"exact time base");
            require(index.read(source,index.sourceEnd+index.sidx.length,new byte[1],0,1)==-1,"EOF");
            require(index.read(source,0,new byte[0],0,0)==0,"empty read");
            System.out.printf("PASS: %d segments, %d ms, %d index bytes, %.0f ms scan%n",index.segments,index.durationUs/1000,index.sidx.length,(System.nanoTime()-start)/1e6);
        }
        try(FileReader normal=new FileReader(args[1])){require(FragmentedMp4Index.build(normal)==null,"ordinary MP4 uses platform source");}
        try(FileReader original=new FileReader(args[0])){
            FragmentedMp4Index.Reader truncated=new FragmentedMp4Index.Reader(){
                public long length(){return 10000;}
                public void read(long at,byte[] out,int offset,int size)throws IOException{original.read(at,out,offset,size);}
            };
            boolean rejected=false;try{FragmentedMp4Index.build(truncated);}catch(IOException expected){rejected=true;}
            require(rejected,"truncated file rejected");
        }
        System.out.println("PASS: ordinary MP4 fallback and truncated file rejection");
    }
}
