package io.nekohasekai.sfa.bg;

import android.os.ParcelFileDescriptor;

interface IRootTunSession {
    ParcelFileDescriptor getTunFd();
    void close();
}
