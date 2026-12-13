"""Offline editor for full video contours and optical-flow suggestions."""
import copy
import json
from pathlib import Path
import queue
import threading
import tkinter as tk
from tkinter import filedialog, messagebox, ttk
import zipfile

import cv2
import numpy as np
from contours import (Video, WIDTH, HEIGHT, KINDS, at_frame, documents, install_span,
                      new_doc, new_track, propagate, put_key, save, vertices, write_dataset)
from engine import video_id
from review import brand, photo

COLORS={"solid":"#ff393e","dashed":"#80ff46","curb":"#ff393e"}
NEW="New boundary"
BG="#101923"


class Editor:
    def __init__(self, root, work):
        self.root=root
        self.work=work
        self.video=self.path=self.doc=self.track_id=None
        self.index=0
        self.draft=[]
        self.undo_stack=[]
        self.dirty=False
        self.job=None
        self.pending=[]
        self.closed=False
        self.scale=1.
        self.offset=(0,0)
        self.pointer=None
        self.timer=None
        root.title("Interfaz RoadView  /  Contours")
        root.geometry(f"{min(1160,root.winfo_screenwidth()-40)}x{min(800,root.winfo_screenheight()-90)}")
        root.configure(bg=BG)
        self.brand_image=photo(brand())
        root.iconphoto(False,self.brand_image)
        root.protocol("WM_DELETE_WINDOW", self.close)
        top=ttk.Frame(root,padding=(8,5)); top.pack(fill="x")
        ttk.Label(top,image=self.brand_image).pack(side="left",padx=(0,8))
        ttk.Button(top,text="Open video",command=self.open_file).pack(side="left")
        self.tracks=ttk.Combobox(top,state="readonly",width=18)
        self.tracks.pack(side="left",padx=5)
        self.tracks.bind("<<ComboboxSelected>>",self.select_track)
        self.kind=ttk.Combobox(top,values=KINDS,state="readonly",width=8)
        self.kind.set("solid"); self.kind.pack(side="left")
        self.kind.bind("<<ComboboxSelected>>",self.change_kind)
        ttk.Button(top,text="New line",command=self.new_line).pack(side="left",padx=5)
        ttk.Button(top,text="Remove line",command=self.remove_track).pack(side="left")
        ttk.Button(top,text="Remove all lines",command=self.remove_all_tracks).pack(side="left",padx=(4,0))
        ttk.Button(top,text="Export contours",command=self.export).pack(side="right")
        self.canvas=tk.Canvas(root,bg="#080d12",highlightthickness=0,takefocus=True)
        self.canvas.pack(fill="both",expand=True)
        self.canvas.bind("<Configure>",lambda e:self.draw())
        self.canvas.bind("<Button-1>",self.press)
        self.canvas.bind("<B1-Motion>",self.drag)
        self.canvas.bind("<ButtonRelease-1>",lambda e:setattr(self,"pointer",None))
        self.canvas.bind("<Button-3>",self.remove_vertex)
        self.canvas.bind("<Control-z>",lambda e:self.undo())
        self.canvas.bind("<Return>",lambda e:self.commit())
        self.canvas.bind("<Left>",lambda e:self.go(self.index-1))
        self.canvas.bind("<Right>",lambda e:self.go(self.index+1))
        nav=ttk.Frame(root,padding=(8,3)); nav.pack(fill="x")
        for label,amount,unit in [("-1 s",-1,"seconds"),("<",-1,"frames"),(">",1,"frames"),("+1 s",1,"seconds")]:
            ttk.Button(nav,text=label,width=5,command=lambda a=amount,u=unit:self.step(a,u)).pack(side="left")
        self.timeline=tk.Scale(nav,from_=0,to=0,orient="horizontal",showvalue=False,command=self.slide,highlightthickness=0)
        self.timeline.pack(side="left",fill="x",expand=True,padx=6)
        self.stamp=ttk.Entry(nav,width=10);self.stamp.pack(side="left")
        self.stamp.bind("<Return>",lambda e:self.jump())
        ttk.Button(nav,text="Go to time",command=self.jump).pack(side="left")
        actions=ttk.Frame(root,padding=(8,3));actions.pack(fill="x")
        ttk.Button(actions,text="Save key + propagate",command=self.commit).pack(side="left")
        ttk.Button(actions,text="Fill to next key",command=self.fill_next).pack(side="left",padx=4)
        ttk.Label(actions,text="Look ahead").pack(side="left")
        self.span=ttk.Combobox(actions,values=("0.5 s","1 s","2 s"),state="readonly",width=5)
        self.span.set("1 s");self.span.pack(side="left",padx=4)
        ttk.Button(actions,text="Undo edit",command=self.undo).pack(side="left")
        ttk.Button(actions,text="Cancel tracking",command=self.cancel).pack(side="right")
        self.position=ttk.Label(root,text="");self.position.pack(anchor="w",padx=10)
        self.status=ttk.Label(root,text="Open a video. Click along the boundary or draw a stroke. Drag a handle to adjust it.")
        self.status.pack(anchor="w",padx=10,pady=(0,5))

    def message(self,msg):
        self.status.configure(text=msg)

    def ready(self):
        if self.job:
            self.message("Tracking is running. Use Cancel tracking to edit or navigate.")
            return False
        return self.video is not None

    def leave(self):
        if self.job:
            self.message("Cancel tracking before changing the video or line.")
            return False
        return not self.dirty or messagebox.askyesno("Discard unsaved edit?","Discard the changes on this frame?",parent=self.root)

    def open_file(self):
        if not self.leave():return
        file=filedialog.askopenfilename(parent=self.root,title="Open original driving video",
               filetypes=[("Driving videos","*.mp4 *.mkv *.m4v *.mov *.avi *.ts *.webm"),("All files","*.*")])
        if file:self.open(Path(file))

    def open(self,path,index=None):
        vid=None
        try:
            vid=Video(path)
            key=video_id(path)
            savepath=self.work/"contours"/(key+".json")
            doc=new_doc(key,vid)
            if savepath.exists():
                existing=json.loads(savepath.read_text(encoding="utf-8"))
                for field in ("format","video_id","frame_count","coordinates"):
                    if existing[field]!=doc[field]:raise ValueError("Video does not match these annotations.")
                doc=existing
            first=int(index if index is not None else min((int(i) for t in doc["tracks"].values() for i in t["keys"]),default=0))
            image=vid.read(first)
        except Exception as e:
            if vid:vid.close()
            messagebox.showerror("Open video",str(e),parent=self.root);return
        if self.video:self.video.close()
        self.video,self.path,self.savepath,self.doc=vid,path,savepath,doc
        self.index,self.image=first,image
        self.track_id=next(iter(doc["tracks"]),None)
        self.timeline.configure(to=vid.frames-1)
        self.dirty=False
        self.set_slider(first)
        self.refresh_tracks();self.load_line()
        self.message("Click or draw a boundary. Enter saves a key. Right-click a handle to remove it.")

    def refresh_tracks(self):
        ids=list(self.doc["tracks"]) if self.doc else []
        self.track_ids=[None]+ids
        values=[NEW]+[f"{i+1}  {self.doc['tracks'][k]['kind']}" for i,k in enumerate(ids)]
        self.tracks.configure(values=values)
        self.tracks.current(self.track_ids.index(self.track_id))
        if self.track_id:self.kind.set(self.doc["tracks"][self.track_id]["kind"])

    def select_track(self,event=None):
        index=self.tracks.current()
        if index==0:
            self.new_line()
            return
        if index<0 or not self.ready() or not self.leave():
            if self.doc:self.refresh_tracks()
            return
        self.track_id=self.track_ids[index];self.refresh_tracks();self.load_line()

    def new_line(self):
        if not self.video:return
        if self.dirty and not self.commit():
            self.refresh_tracks()
            return
        self.track_id=None
        self.refresh_tracks()
        self.load_line()
        self.canvas.focus_set()
        self.message("Choose the type and draw another boundary. New line saves it on this frame.")

    def change_kind(self,event=None):
        if not self.video:
            if self.doc:self.refresh_tracks()
            return
        if self.track_id:
            self.dirty=True
        self.draw()

    def load_line(self):
        pts,source=at_frame(self.doc["tracks"][self.track_id],self.index) if self.track_id else (None,None)
        self.origin=source
        if pts and source=="propagated":
            reduced=cv2.approxPolyDP(np.asarray(pts,np.float32),1.2,False).reshape(-1,2)
            self.draft=reduced.tolist()
        else:self.draft=copy.deepcopy(pts) if pts else []
        self.undo_stack=[];self.dirty=False;self.pointer=None
        if self.track_id:self.kind.set(self.doc["tracks"][self.track_id]["kind"])
        self.draw()

    def draw(self):
        if not self.video:return
        c=self.canvas; w,h=c.winfo_width(),c.winfo_height()
        if min(w,h)<4:return
        sw=min(w/WIDTH,h/HEIGHT);dw,dh=max(1,round(WIDTH*sw)),max(1,round(HEIGHT*sw))
        self.scale=sw; ox,oy=(w-dw)/2,(h-dh)/2;self.offset=ox,oy
        bgkey=(id(self.image),dw,dh)
        if getattr(self,"bgkey",None)!=bgkey:
            self.picture=photo(cv2.resize(self.image,(dw,dh),interpolation=cv2.INTER_LINEAR))
            self.bgkey=bgkey
        c.delete("all");c.create_image(ox,oy,image=self.picture,anchor="nw")
        def line(pts,kind,selected):
            if not pts:return
            points=[(ox+p[0]*sw,oy+p[1]*sw) for p in pts]
            if len(points)>1:
                c.create_line(*points,fill="#0b1014",width=5 if selected else 3)
                c.create_line(*points,fill=COLORS[kind],dash=(9,5) if kind=="dashed" else (),
                              width=3 if selected else 2)
            if selected:
                for x,y in points:c.create_oval(x-3,y-3,x+3,y+3,fill="white",outline=COLORS[kind])
        count=0
        for tid,t in self.doc["tracks"].items():
            pts,_=at_frame(t,self.index)
            if pts:count+=1
            if tid!=self.track_id:line(pts,t["kind"],False)
        line(self.draft,self.kind.get(),True)
        sec=self.index/self.video.fps
        source="edited" if self.dirty else self.origin or "no contour on this frame"
        self.position.configure(text=f"{self.path.name}     {int(sec)//60:02d}:{sec%60:05.2f}     frame {self.index} / {self.video.frames-1}     {count} saved here     {source}")

    def pos(self,e):
        x=(e.x-self.offset[0])/self.scale;y=(e.y-self.offset[1])/self.scale
        if 0<=x<=WIDTH-1 and 0<=y<=HEIGHT-1:return [round(x,2),round(y,2)]
        return None

    def nearest(self,p):
        if not self.draft:return None
        d=np.linalg.norm(np.asarray(self.draft)-p,axis=1); i=int(np.argmin(d))
        return i if d[i]<=max(4,8/self.scale) else None

    def remember(self):
        self.undo_stack=(self.undo_stack+[copy.deepcopy(self.draft)])[-30:]

    def press(self,e):
        if not self.video:return
        self.canvas.focus_set()
        p=self.pos(e)
        if p is None:return
        i=self.nearest(p)
        self.remember()
        if i is not None:
            self.pointer=("move",i);return
        # A click close to a segment inserts an editable vertex at that spot.
        if len(self.draft)>1:
            a=np.asarray(self.draft[:-1]); b=np.asarray(self.draft[1:]); ab=b-a
            u=np.clip(np.sum((p-a)*ab,axis=1)/np.maximum(.001,(ab*ab).sum(axis=1)),0,1)
            dist=np.linalg.norm(a+u[:,None]*ab-p,axis=1)
            j=int(np.argmin(dist))
            if dist[j]<max(3,6/self.scale):
                self.draft.insert(j+1,p);self.pointer=("move",j+1);self.dirty=True;self.draw();return
        self.draft.append(p);self.pointer=("stroke",len(self.draft)-1)
        self.dirty=True;self.draw()

    def drag(self,e):
        if not self.pointer:return
        p=self.pos(e)
        if p is None:return
        mode,i=self.pointer
        if mode=="move":self.draft[i]=p
        elif np.linalg.norm(np.asarray(p)-self.draft[-1])>=7 and len(self.draft)<1024:self.draft.append(p)
        else:return
        self.dirty=True;self.draw()

    def remove_vertex(self,e):
        if not self.video:return
        p=self.pos(e);i=self.nearest(p) if p is not None else None
        if i is not None:
            self.remember();self.draft.pop(i);self.dirty=True;self.draw()

    def undo(self):
        if self.video and self.undo_stack:
            self.draft=self.undo_stack.pop();self.dirty=True;self.draw()

    def set_slider(self,i):
        if int(self.timeline.get())!=i:self.timeline.set(i)

    def slide(self,value):
        if not self.video or int(value)==self.index:return
        if self.timer:self.root.after_cancel(self.timer)
        self.timer=self.root.after(100,lambda:self.go(int(value)))

    def step(self,amount,unit):
        if self.video:
            frames=round(amount*self.video.fps) if unit=="seconds" else amount
            self.go(self.index+frames)

    def go(self,i):
        if self.timer:self.root.after_cancel(self.timer)
        self.timer=None
        if not self.video:return
        i=max(0,min(self.video.frames-1,int(i)))
        if i==self.index:return
        if not self.ready() or not self.leave():
            self.set_slider(self.index);return
        try:image=self.video.read(i)
        except Exception as e:
            self.message(str(e));self.set_slider(self.index);return
        self.image=image;self.index=i;self.set_slider(i);self.load_line()

    def jump(self):
        if not self.video:return
        try:
            seconds=0.
            for part in self.stamp.get().strip().split(":"):seconds=seconds*60+float(part)
            self.go(round(seconds*self.video.fps))
        except (ValueError,OverflowError):self.message("Enter seconds or mm:ss, for example 12:34.5.")

    def persist(self,before):
        try:save(self.savepath,self.doc)
        except Exception as err:
            self.doc=before;self.message(f"Save failed: {err}");return False
        return True

    def commit(self):
        if not self.video:return False
        try:pts=vertices(self.draft)
        except ValueError as e:self.message(str(e));return
        before=copy.deepcopy(self.doc);last_id=self.track_id
        if not self.track_id:self.track_id=new_track(self.doc,self.kind.get())
        tr=self.doc["tracks"][self.track_id];tr["kind"]=self.kind.get()
        put_key(tr,self.index,pts)
        if not self.persist(before):
            self.track_id=last_id;self.refresh_tracks();return
        self.refresh_tracks();self.load_line()
        keys=sorted(map(int,tr["keys"]));j=keys.index(self.index)
        tasks=[]
        # Nearby keys fill automatically. Joining very distant sections is explicit.
        max_gap=self.video.fps*8
        if j>0 and self.index-keys[j-1]<=max_gap:tasks.append((keys[j-1],self.index,True))
        if j+1<len(keys) and keys[j+1]-self.index<=max_gap:tasks.append((self.index,keys[j+1],True))
        else:
            end=min(self.video.frames-1,self.index+max(1,round(float(self.span.get().split()[0])*self.video.fps)))
            if end>self.index:tasks.append((self.index,end,False))
        if tasks:self.run(tasks,self.track_id)
        else:self.message("Keyframe saved.")
        return True

    def fill_next(self):
        if not self.ready() or self.dirty or not self.track_id:
            self.message("Save your line and select a frame between two saved keys.");return
        keys=sorted(map(int,self.doc["tracks"][self.track_id]["keys"]))
        a=[i for i in keys if i<=self.index];b=[i for i in keys if i>self.index]
        if not a or not b:
            self.message("This interval needs a saved key at each end.");return
        self.run([(a[-1],b[0],True)],self.track_id)

    def run(self,tasks,track_id):
        if self.job:
            self.pending.append((tasks,track_id))
            self.message("Key saved. Tracking queued. You can draw the next line.")
            return
        out=queue.Queue();cancel=threading.Event()
        path=self.path; keys=copy.deepcopy(self.doc["tracks"][track_id]["keys"])
        def worker():
            vid=None
            try:
                vid=Video(path);results=[]
                for a,b,both in tasks:
                    def progress(i):
                        if i%10==0:out.put(("progress",f"Tracking frame {i} in {a}–{b}…"))
                    results.append(propagate(vid,a,b,keys[str(a)],keys[str(b)] if both else None,cancel.is_set,progress))
                out.put(("done",results))
            except Exception as e:out.put(("error",str(e)))
            finally:
                if vid:vid.close()
        self.job=cancel;self.message("Saved. Tracking against the original video…")
        threading.Thread(target=worker,daemon=True).start()
        def poll():
            if self.closed:return
            while not out.empty():
                tag,val=out.get()
                if tag=="progress":self.message(val);continue
                was_cancelled=cancel.is_set()
                self.job=None
                if tag=="error" or was_cancelled:
                    self.pending.clear()
                    self.message("Saved keys retained. "+("Propagation cancelled." if was_cancelled else str(val)));return
                # Another edit of this same line supersedes the older job.
                if keys!=self.doc["tracks"][track_id]["keys"]:
                    self.next_job()
                    return
                before=copy.deepcopy(self.doc);used=expected=0
                for span in val:
                    install_span(self.doc["tracks"][track_id],span)
                    used+=len(span["frames"]);expected+=abs(span["end"]-span["start"])-(len(span["anchors"])-1)
                if self.persist(before):
                    if self.track_id==track_id and not self.dirty:
                        self.load_line()
                    else:
                        self.draw()
                    self.message(f"Saved {used} / {expected} suggested frames. Scrub to inspect. Add a key where tracking is missing or drifts.")
                    self.next_job()
                else:
                    self.pending.clear()
                return
            self.root.after(80,poll)
        self.root.after(80,poll)

    def next_job(self):
        if self.pending:
            self.run(*self.pending.pop(0))

    def cancel(self):
        if self.job:self.job.set()

    def remove_track(self):
        if not self.ready() or not self.track_id:return
        if not messagebox.askyesno("Remove boundary?","Remove this entire boundary and its saved frames from the workspace?",parent=self.root):return
        before=copy.deepcopy(self.doc);del self.doc["tracks"][self.track_id]
        if self.persist(before):
            self.track_id=None;self.refresh_tracks();self.load_line()

    def remove_all_tracks(self):
        if not self.ready():return
        if not self.doc["tracks"]:
            self.message("There are no saved lines in this video.")
            return
        if not messagebox.askyesno(
                "Remove all boundaries?",
                "Remove every saved boundary and its propagated frames from this video?",
                parent=self.root):
            return
        before=copy.deepcopy(self.doc)
        self.doc["tracks"]={}
        if self.persist(before):
            self.track_id=None
            self.draft=[]
            self.dirty=False
            self.refresh_tracks()
            self.load_line()
            self.message("All saved lines for this video were removed.")

    def export(self):
        if self.job or self.dirty:
            self.message("Finish tracking and save the current edit before exporting.");return
        docs=list(documents(self.work))
        if not any(d["tracks"] for d in docs):
            self.message("Save a contour first.");return
        path=filedialog.asksaveasfilename(parent=self.root,defaultextension=".zip",initialfile="RoadView-contours.zip",filetypes=[("ZIP","*.zip")])
        if not path:return
        import tempfile, os
        with tempfile.NamedTemporaryFile(dir=Path(path).parent,delete=False) as t:tmp=Path(t.name)
        try:
            with zipfile.ZipFile(tmp,"w",compression=zipfile.ZIP_DEFLATED) as z:write_dataset(z,docs)
            os.replace(tmp,path);self.message("Exported contours to "+str(path))
        except Exception as e:messagebox.showerror("Export failed",str(e),parent=self.root)
        finally:tmp.unlink(missing_ok=True)

    def close(self):
        if self.job:self.job.set()
        if self.dirty and not messagebox.askyesno("Close editor?","Discard the unsaved edit?",parent=self.root):return
        self.closed=True
        if self.timer:self.root.after_cancel(self.timer)
        if self.video:self.video.close()
        self.root.destroy()


def run_editor(work, path=None, parent=None, index=None):
    root=tk.Toplevel(parent) if parent else tk.Tk()
    ui=Editor(root,work)
    if path:root.after(50,lambda:ui.open(Path(path),index))
    else:root.after(50,ui.open_file)
    if parent is None:root.mainloop()
    return ui

