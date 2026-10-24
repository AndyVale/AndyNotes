# App-owned JNI uses symbol-name lookup; keep this narrow native boundary stable.
-keep,allowoptimization class com.andyvale.notetaking.engine.pdf.PdfNative {
    native <methods>;
}
