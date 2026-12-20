package home.ace.drop;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.TimeUnit;

final class Root {
    static final String DIR = "/data/local/tmp/awdl";
    static Process open(String cmd) throws IOException {
        return new ProcessBuilder("su","-M","-c","cd "+DIR+" || exit 1; export HOME="+DIR+"; umask 077; "+cmd)
                .redirectErrorStream(true).start();
    }
    static String run(String cmd) throws Exception {
        Process p = open(cmd);
        p.getOutputStream().close();
        if (!p.waitFor(100,TimeUnit.SECONDS)) {p.destroy();throw new IOException("操作超时");}
        StringBuilder b=new StringBuilder();
        try(BufferedReader r=reader(p)) {
            String line;
            while((line=r.readLine())!=null) b.append(line).append("\n");
        }
        String result=b.toString().trim();
        if(p.exitValue()!=0) throw new IOException(result.isEmpty()?"未获 KernelSU 授权或命令失败":result);
        return result;
    }
    static BufferedReader reader(Process p){
        return new BufferedReader(new InputStreamReader(p.getInputStream(), StandardCharsets.UTF_8));
    }
    static String check() throws Exception {
        if(!"0".equals(run("id -u"))) throw new IOException("请在 KernelSU 中授权「隔空投送」");
        return "KernelSU 已授权";
    }
}
