package com.andyvale.notetaking;

import android.database.Cursor;
import android.database.MatrixCursor;
import android.os.CancellationSignal;
import android.os.ParcelFileDescriptor;
import android.provider.DocumentsContract.Document;
import android.provider.DocumentsContract.Root;
import android.provider.DocumentsProvider;
import java.io.File;
import java.io.FileNotFoundException;
import java.io.IOException;
import java.util.HashMap;
import java.util.Map;

/** Disposable test data only. Framework-only to run independently of the target APK. */
public final class ExportTestDocumentsProvider extends DocumentsProvider {
    private File root() { File root=new File(getContext().getFilesDir(),"export-fixtures");root.mkdirs();return root; }
    private File file(String id) {
        for(String part:id.split("/",-1))if(part.isEmpty()||part.equals(".")||part.equals(".."))throw new IllegalArgumentException();
        File f=new File(root(),id);
        try { if(!f.getCanonicalPath().startsWith(root().getCanonicalPath()+File.separator))throw new IllegalArgumentException(); }
        catch(IOException error) { throw new IllegalArgumentException(error); }
        return f;
    }
    @Override public boolean onCreate() { return true; }
    private void add(MatrixCursor cursor,Map<String,Object> values) {
        String[] columns=cursor.getColumnNames();Object[] row=new Object[columns.length];
        for(int i=0;i<columns.length;i++)row[i]=values.get(columns[i]);cursor.addRow(row);
    }
    @Override public Cursor queryRoots(String[] projection) {
        MatrixCursor result=new MatrixCursor(projection!=null?projection:new String[]{Root.COLUMN_ROOT_ID,Root.COLUMN_DOCUMENT_ID,Root.COLUMN_TITLE,Root.COLUMN_FLAGS});
        Map<String,Object> values=new HashMap<>();values.put(Root.COLUMN_ROOT_ID,"root");values.put(Root.COLUMN_DOCUMENT_ID,"root");values.put(Root.COLUMN_TITLE,"NoteTaking export tests");
        values.put(Root.COLUMN_FLAGS,Root.FLAG_SUPPORTS_CREATE|Root.FLAG_SUPPORTS_IS_CHILD);values.put(Root.COLUMN_MIME_TYPES,"*/*");values.put(Root.COLUMN_AVAILABLE_BYTES,root().getUsableSpace());
        file("root").mkdirs();add(result,values);return result;
    }
    private MatrixCursor cursor(String[] projection) { return new MatrixCursor(projection!=null?projection:new String[]{Document.COLUMN_DOCUMENT_ID,Document.COLUMN_DISPLAY_NAME,Document.COLUMN_MIME_TYPE,Document.COLUMN_FLAGS,Document.COLUMN_SIZE}); }
    private void row(MatrixCursor cursor,String id) {
        File f=file(id);Map<String,Object> values=new HashMap<>();values.put(Document.COLUMN_DOCUMENT_ID,id);values.put(Document.COLUMN_DISPLAY_NAME,f.getName());
        String mime=f.isDirectory()?Document.MIME_TYPE_DIR:f.getName().endsWith(".xopp")?"application/x-xopp":f.getName().endsWith(".pdf")?"application/pdf":"application/json";
        values.put(Document.COLUMN_MIME_TYPE,mime);values.put(Document.COLUMN_FLAGS,Document.FLAG_SUPPORTS_WRITE|Document.FLAG_SUPPORTS_DELETE|(f.isDirectory()?Document.FLAG_DIR_SUPPORTS_CREATE:0));values.put(Document.COLUMN_SIZE,f.length());add(cursor,values);
    }
    @Override public Cursor queryDocument(String id,String[] projection) { MatrixCursor result=cursor(projection);row(result,id);return result; }
    @Override public Cursor queryChildDocuments(String parent,String[] projection,String sortOrder) {
        MatrixCursor result=cursor(projection);File[] files=file(parent).listFiles();if(files!=null)for(File f:files)row(result,parent+"/"+f.getName());return result;
    }
    @Override public String createDocument(String parent,String mime,String displayName) throws FileNotFoundException {
        if(displayName.contains("/")||displayName.equals(".."))throw new IllegalArgumentException();
        if(parent.contains("reuse-parent") && mime.equals(Document.MIME_TYPE_DIR))return parent;
        if(parent.contains("delay-create"))try { Thread.sleep(1200); } catch(InterruptedException error) { Thread.currentThread().interrupt();throw new FileNotFoundException(); }
        File dir=file(parent);dir.mkdirs();String name=displayName;int count=1;while(new File(dir,name).exists())name=displayName+" ("+(count++)+")";
        String id=parent+"/"+name;File f=file(id);
        try { if(mime.equals(Document.MIME_TYPE_DIR)?!f.mkdir():!f.createNewFile())throw new IOException(); }
        catch(IOException error) { throw new FileNotFoundException("Disposable file creation failed"); }
        return id;
    }
    private boolean remove(File file) { File[] children=file.listFiles();if(children!=null)for(File child:children)if(!remove(child))return false;return file.delete(); }
    @Override public void deleteDocument(String id) throws FileNotFoundException { if(!remove(file(id)))throw new FileNotFoundException(); }
    @Override public ParcelFileDescriptor openDocument(String id,String mode,CancellationSignal signal) throws FileNotFoundException {
        if(signal!=null)signal.throwIfCanceled();if(id.contains("fail-write")&&mode.contains("w"))throw new FileNotFoundException("Injected provider failure");
        if (id.endsWith("/blocked-read.pdf") && mode.equals("r")) {
            File marker = file(id + ".reading");
            try {
                if (!marker.createNewFile()) throw new FileNotFoundException();
                for (int i = 0; i < 500; i++) {
                    if (signal != null) signal.throwIfCanceled();
                    Thread.sleep(20);
                }
            } catch (IOException | InterruptedException error) {
                throw new FileNotFoundException();
            } finally {
                marker.delete();
            }
            throw new FileNotFoundException();
        }
        return ParcelFileDescriptor.open(file(id),ParcelFileDescriptor.parseMode(mode));
    }
    @Override public boolean isChildDocument(String parent,String child) { return child.startsWith(parent+"/"); }
}
