package com.interfaz.camera;

import android.view.Surface;

interface IFrontPreview {
    boolean attach(IBinder owner, in Surface output);
    oneway void requestFrame(IBinder owner);
    oneway void detach(IBinder owner);
}
