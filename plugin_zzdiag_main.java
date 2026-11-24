void onLoad() {
    try {
        java.io.File f = new java.io.File("/sdcard/Android/media/com.tencent.mm/WAuxiliary/Plugin/ZZDiag/loaded.txt");
        java.io.FileWriter w = new java.io.FileWriter(f, true);
        w.write("loaded " + System.currentTimeMillis() + "\n");
        w.close();
    } catch (Throwable t) {}
    try {
        java.io.File f2 = new java.io.File(hostContext.getFilesDir(), "zzdiag_loaded.txt");
        java.io.FileWriter w2 = new java.io.FileWriter(f2, true);
        w2.write("loaded " + System.currentTimeMillis() + "\n");
        w2.close();
    } catch (Throwable t) {}
    log("ZZDiag plugin onLoad");
}
