package harness;

import bsh.Interpreter;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/** 模拟 WA 的 loadJava：把插件目录下的脚本加载到同一解释器命名空间 */
public class WaRuntime {
    private final Interpreter interp;
    private final Path pluginDir;

    public WaRuntime(Interpreter interp, Path pluginDir) {
        this.interp = interp;
        this.pluginDir = pluginDir;
    }

    public void loadJava(String path) {
        try {
            Path f = pluginDir.resolve(path);
            String code = new String(Files.readAllBytes(f), StandardCharsets.UTF_8);
            interp.eval(code, interp.getNameSpace());
        } catch (Exception e) {
            throw new RuntimeException("loadJava failed: " + path + " -> " + e, e);
        }
    }

    public void evalFile(String path) throws Exception {
        Path f = pluginDir.resolve(path);
        String code = new String(Files.readAllBytes(f), StandardCharsets.UTF_8);
        interp.eval(code, interp.getNameSpace());
    }

    public void evalText(String code) throws Exception {
        interp.eval(code, interp.getNameSpace());
    }
}
