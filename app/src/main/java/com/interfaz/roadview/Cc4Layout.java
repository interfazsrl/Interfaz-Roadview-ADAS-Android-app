package com.interfaz.roadview;

import android.graphics.Insets;
import android.os.Build;
import android.view.View;
import android.view.Window;
import android.view.WindowInsets;
import android.view.WindowManager;
import android.widget.FrameLayout;

/** CC4 SystemUI keeps the top bar on screen even when an app asks for immersive mode. */
final class Cc4Layout {
    private Cc4Layout(){}

    static boolean matches(String model){
        if(model==null)return false;
        String id=model.replaceAll("[\\s_-]","");
        return "CC4".equalsIgnoreCase(id) || "CC4PRO".equalsIgnoreCase(id);
    }

    static void showSystemBars(Window window){
        window.clearFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN);
        window.getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_VISIBLE);
        if(Build.VERSION.SDK_INT>=30)window.setDecorFitsSystemWindows(true);
    }

    // Keep preview, calibration and touch coordinates in one shared content rectangle.
    static View wrap(View content){
        FrameLayout bounds=new FrameLayout(content.getContext());
        bounds.addView(content,new FrameLayout.LayoutParams(-1,-1));
        bounds.setOnApplyWindowInsetsListener((v,insets)->{
            fitBars(v);
            return insets;
        });
        bounds.addOnLayoutChangeListener((v,l,t,r,b,ol,ot,or,ob)->fitBars(v));
        return bounds;
    }

    private static void fitBars(View view){
        WindowInsets insets=view.getRootWindowInsets();
        if(insets==null || view.getWidth()==0 || view.getHeight()==0)return;
        Insets safe;
        if(Build.VERSION.SDK_INT>=30){
            safe=Insets.max(insets.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout()),
                insets.getInsetsIgnoringVisibility(WindowInsets.Type.statusBars()));
        }else{
            safe=insets.getSystemWindowInsets();
        }
        // Decor often fits the bars already. Only reserve any overlap left in this window.
        View decor=view.getRootView();
        int[] origin=new int[2];
        view.getLocationInWindow(origin);
        view.setPadding(Math.max(0,safe.left-origin[0]),Math.max(0,safe.top-origin[1]),
            Math.max(0,safe.right-(decor.getWidth()-origin[0]-view.getWidth())),
            Math.max(0,safe.bottom-(decor.getHeight()-origin[1]-view.getHeight())));
    }
}
