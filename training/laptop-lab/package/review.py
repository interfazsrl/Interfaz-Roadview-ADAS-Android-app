"""Optional point review. No browser, local server or video upload."""
from engine import *
import tkinter as tk
from tkinter import messagebox
from fit import train
import base64
import re
import threading
import queue

BG="#0b121a"
PANEL="#14212e"
INK="#ecf4fb"
MUTED="#9bb1c4"
ACCENT="#42e7c3"
WARN="#ff986b"


def brand():
    svg=(HERE/"interfaz-a.svg").read_text(encoding="utf-8")
    token=re.search(r'data:image/jpeg;base64,([^"]+)',svg).group(1)
    picture=cv2.imdecode(np.frombuffer(base64.b64decode(token),np.uint8),1)
    x,y,w,h=map(int,re.search(r'viewBox="([^"]+)"',svg).group(1).split())
    crop=picture[y:y+h,x:x+w].copy()
    mask=np.zeros((h,w),np.uint8)
    cv2.fillConvexPoly(mask,np.array([[71,2],[142,123],[1,123]],np.int32),255)
    rgba=cv2.cvtColor(crop,cv2.COLOR_BGR2BGRA)
    rgba[:,:,3]=mask
    return cv2.resize(rgba,(36,31),interpolation=cv2.INTER_AREA)


def photo(array):
    return tk.PhotoImage(data=base64.b64encode(cv2.imencode(".png",array)[1]).decode())


def shortlist(work,limit=24):
    candidates=[]
    for file in sorted((work/"cache").glob("*/*.npz")):
        if file.with_suffix(".json").exists():continue
        with np.load(file,allow_pickle=False) as data:
            if data["holdout"] or len(data["raw"])==0: continue
            candidates.append((float(data["score"]),file,float(data["seconds"])))
    candidates.sort(key=lambda r:-r[0])
    selected=[]
    for item in candidates:
        _,file,seconds=item
        if any(file.parent==old.parent and abs(seconds-t)<12 for _,old,t in selected):
            continue
        selected.append(item)
        if len(selected)>=limit:break
    return selected


class Review:
    def __init__(self,root,work,items):
        self.root=root
        self.work=work
        self.items=items
        self.i=0
        self.brush=1
        self.show=True
        self.buttons={}
        self.fitting=False
        self.dirty=False
        root.title("Interfaz  /  RoadView Lane Lab")
        root.configure(bg=BG)
        width=min(1220,root.winfo_screenwidth()-80,int((root.winfo_screenheight()-305)*16/9))
        self.w=max(640,int(width)//16*16); self.h=self.w*9//16
        self.scale=self.w/640.
        root.resizable(False,False)
        header=tk.Frame(root,bg=BG)
        header.pack(fill="x",padx=16,pady=(12,8))
        self.logo=photo(brand())
        tk.Label(header,image=self.logo,bg=BG).pack(side="left",padx=(0,12))
        self.title=tk.Label(header,text="Lane review",font=("Segoe UI",14,"bold"),bg=BG,fg=INK)
        self.title.pack(side="left")
        self.pos=tk.Label(header,font=("Segoe UI",10,"bold"),bg=BG,fg=ACCENT)
        self.pos.pack(side="right")
        self.canvas=tk.Canvas(root,width=self.w,height=self.h,bg="#05080c",highlightthickness=0,cursor="crosshair")
        self.canvas.pack(padx=16)
        self.image=self.canvas.create_image(0,0,anchor="nw")
        self.canvas.bind("<Button-1>",self.begin)
        self.canvas.bind("<B1-Motion>",self.paint)
        line=tk.Frame(root,bg=BG)
        line.pack(fill="x",padx=16,pady=(8,4))
        for value,text,color in [(1,"1   Paint",ACCENT),(0,"2   Not paint",WARN),(-1,"3   Ignore","#b9b9e6")]:
            self.buttons[value]=self.button(line,text,lambda v=value:self.choose(v),color)
        self.button(line,"Undo",self.undo)
        self.button(line,"Show / hide",self.toggle)
        self.message=tk.Label(root,anchor="w",font=("Segoe UI",10),bg=BG,fg=MUTED,wraplength=self.w-10,justify="left")
        self.message.pack(padx=16,fill="x",pady=(1,5))
        line=tk.Frame(root,bg=BG)
        line.pack(fill="x",padx=16,pady=(2,13))
        self.button(line,"Back",lambda:self.change(-1))
        self.button(line,"Skip",lambda:self.change(1))
        self.button(line,"Exclude frame",lambda:self.save(True),WARN)
        self.button(line,"Save + next",lambda:self.save(False),ACCENT)
        self.button(line,"Contours…",self.contours)
        self.fitbtn=self.button(line,"Fit + export",self.fit,ACCENT,"right")
        root.bind("<Key-1>",lambda e:self.choose(1))
        root.bind("<Key-2>",lambda e:self.choose(0))
        root.bind("<Key-3>",lambda e:self.choose(-1))
        root.bind("<Control-z>",lambda e:self.undo())
        root.bind("<Return>",lambda e:self.save(False))
        root.bind("<space>",lambda e:self.toggle())
        root.protocol("WM_DELETE_WINDOW",self.close)
        self.choose(1)
        self.load()

    def button(self,parent,text,action,color=INK,side="left"):
        b=tk.Button(parent,text=text,command=action,font=("Segoe UI",10,"bold"),relief="flat",bd=0,padx=10,pady=6,
                    highlightthickness=0,bg=PANEL,fg=color,activebackground=ACCENT,activeforeground=BG,cursor="hand2",takefocus=0)
        b.pack(side=side,padx=(0,5))
        return b

    def contours(self):
        from contour_editor import run_editor
        from tkinter import filedialog
        meta=read_json(self.file.parent/"video.json",{})
        path=Path(meta.get("source_path",""))
        if not path.is_file() or video_id(path)!=self.file.parent.name:
            selected=filedialog.askopenfilename(parent=self.root,title="Locate the original video: "+meta.get("name",""))
            if not selected:return
            path=Path(selected)
            if video_id(path)!=self.file.parent.name:
                messagebox.showerror("Different video","Select the same recording that produced this sample.",parent=self.root)
                return
        run_editor(self.work,path,parent=self.root,index=int(self.file.stem))

    def choose(self,value):
        self.brush=value
        for v,b in self.buttons.items():
            color={1:ACCENT,0:WARN,-1:"#b9b9e6"}[v]
            b.configure(bg=color if v==value else PANEL,fg=BG if v==value else color)

    def load(self):
        _,self.file,t=self.items[self.i]
        self.title.configure(text=f"Lane review    /    {int(t)//60:02d}:{int(t)%60:02d}")
        meta=read_json(self.file.parent/"video.json",{})
        self.pos.configure(text=f"{self.i+1:02d}  /  {len(self.items)}     {meta.get('name','video')[:34]}")
        with np.load(self.file,allow_pickle=False) as data:
            self.frame=cv2.imdecode(data["jpeg"],cv2.IMREAD_COLOR)
            self.xy=data["raw"][:,1:3]*np.array([640.,360.])
            self.base=data["labels"].copy()
        self.edits=read_json(self.file.with_suffix(".json"),{}).get("edits",{})
        self.stack=[]
        self.dirty=False
        self.draw()
        self.message.configure(text="Green = paint   /   Orange = background   /   Gray = uncertain. Drag over points to correct. Space hides points.")

    def draw(self):
        pic=self.frame.copy()
        if self.show:
            for i,(x,y) in enumerate(self.xy):
                manual=str(i) in self.edits
                v=self.edits.get(str(i),int(self.base[i]))
                c={1:(143,244,45),0:(55,114,255),-1:(174,158,149)}[v]
                loc=(round(x),round(y))
                if manual: cv2.circle(pic,loc,3,(252,252,252),-1)
                cv2.circle(pic,loc,2 if (manual or v!=-1) else 1,c,-1)
        self.current=photo(cv2.resize(pic,(self.w,self.h)))
        self.canvas.itemconfigure(self.image,image=self.current)

    def toggle(self):
        self.show=not self.show
        self.draw()

    def begin(self,e):
        if self.fitting:return
        self.stack.append(self.edits.copy())
        self.stack=self.stack[-30:]
        self.paint(e)

    def paint(self,e):
        if self.fitting:return
        ids=np.where(np.sum((self.xy-[e.x/self.scale,e.y/self.scale])**2,axis=1)<=10**2)[0]
        if not len(ids):
            self.message.configure(text="No RoadView paint candidate here. This tool only edits existing sample points.")
            return
        for i in ids: self.edits[str(i)]=self.brush
        self.dirty=True
        self.show=True
        self.message.configure(text=f"{len(self.edits)} edited points. Save + next to keep them, or Ctrl+Z to undo a stroke.")
        self.draw()

    def undo(self):
        if self.fitting or not self.stack:return
        self.edits=self.stack.pop()
        self.dirty=True
        self.draw()

    def change(self,amount):
        if self.fitting:return
        if self.dirty and not messagebox.askyesno("Discard edits?","Discard unsaved edits for this frame?"):return
        self.i=max(0,min(self.i+amount,len(self.items)-1))
        self.load()

    def write(self,skip=False):
        atomic_json(self.file.with_suffix(".json"),{"skip":skip,"edits":self.edits})
        self.dirty=False

    def save(self,skip=False):
        if self.fitting:return
        self.write(skip)
        if self.i+1<len(self.items):
            self.change(1)
        else:
            self.message.configure(text="Review batch complete. Fit + export uses your saved corrections. Reopen Review for another batch.")

    def fit(self):
        if self.fitting:return
        if self.dirty:self.write()
        self.fitting=True
        self.fitbtn.configure(state="disabled")
        self.message.configure(text="Fitting candidate and checking the reserved examples...")
        done=queue.Queue()
        def run():
            try:done.put(train(self.work))
            except Exception as e:done.put(e)
        def poll():
            if done.empty():
                self.root.after(150,poll)
                return
            item=done.get()
            self.fitting=False
            self.fitbtn.configure(state="normal")
            if isinstance(item,Exception):
                messagebox.showerror("Fit failed",str(item))
                return
            report,path=item
            prefix="Review required. " if report["regression_on_reference"] else ""
            self.message.configure(text=prefix+"Candidate saved. "+str(path.parent.name))
            if os.name=="nt":os.startfile(str(path.parent))
        threading.Thread(target=run,daemon=False).start()
        poll()

    def close(self):
        if self.fitting:return
        if self.dirty and not messagebox.askyesno("Close","Discard unsaved edits?"):return
        self.root.destroy()


def review(work):
    queue_items=shortlist(work)
    if not queue_items:
        from contour_editor import run_editor
        print("No pending point samples. Opening the contour editor.")
        run_editor(work)
        return
    root=tk.Tk()
    Review(root,work,queue_items)
    root.mainloop()
