package com.andyvale.notetaking.engine.pdf;
import android.os.ParcelFileDescriptor;
import android.os.Bundle;
// Bounded synchronous transport: client invokes off main; native work is serialized per process.
interface IPdfWorker {
    Bundle execute(long requestId, int operation, in ParcelFileDescriptor input, in @nullable ParcelFileDescriptor output,
                   in ParcelFileDescriptor request, int page, int width, int height);
    oneway void cancel(long requestId);
}
