package com.andyvale.notetaking;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.os.ResultReceiver;
import android.provider.DocumentsContract;
import java.io.File;

/** Framework-only because this test APK's provider process has no target-app Kotlin classpath. */
public final class ExportTestGrantActivity extends Activity {
    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        String root=getIntent().getStringExtra("root");
        if(root==null || !root.matches("[A-Za-z0-9_-]{1,100}"))throw new IllegalArgumentException();
        String target=getPackageName().replaceFirst("\\.test$", "");
        if(!target.endsWith(".xoppexportproof") && !target.endsWith(".xoppimportproof"))throw new IllegalArgumentException();
        new File(getFilesDir(),"export-fixtures/"+root).mkdirs();
        grantUriPermission(target,DocumentsContract.buildTreeDocumentUri(getPackageName()+".export-test.documents",root),
                Intent.FLAG_GRANT_READ_URI_PERMISSION|Intent.FLAG_GRANT_WRITE_URI_PERMISSION|Intent.FLAG_GRANT_PREFIX_URI_PERMISSION);
        ResultReceiver reply=getIntent().getParcelableExtra("reply",ResultReceiver.class);
        if(reply!=null)reply.send(1,new Bundle());
        finish();
    }
}
