package com.andyvale.notetaking.engine.text;
import android.os.ParcelFileDescriptor;
// App-private source-to-vector transport. Source is data; no URI/path/code operation exists.
interface IOfflineMathWorker {
    ParcelFileDescriptor render(long requestId, String source, boolean display);
    long blockedRequests();
    boolean injectionProbe();
    int workerPid();
    oneway void cancel(long requestId);
}
