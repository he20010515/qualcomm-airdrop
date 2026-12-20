package home.ace.drop;

import android.content.*;
import android.database.Cursor;
import android.net.Uri;
import android.provider.MediaStore;
import android.provider.OpenableColumns;
import android.webkit.MimeTypeMap;
import java.io.*;
import java.util.*;
import org.json.JSONArray;

final class Files {
    static String quote(String name){return "'"+name.replace("'","'\\''")+"'";}
    static String safe(String s){
        String clean=s.replaceAll("[\\p{Cc}\\p{Cf}/\\\\]","_").trim();
        if(clean.startsWith(".")||clean.startsWith("-")) clean="_"+clean;
        return clean.isEmpty()?"AirDrop.bin":clean;
    }
    static void copy(InputStream in,OutputStream out) throws Exception {
        byte[] buf=new byte[131072];
        int n;
        while((n=in.read(buf))>=0){
            if(Transfer.cancelled)throw new IOException("取消");
            out.write(buf,0,n);
        }
    }
    // Cache + temporary compressed archive, or staging + public copy.
    static long budget(Context c){
        long free=c.getCacheDir().getUsableSpace();
        return Math.min(16L<<30, Math.max(0, free-(512L<<20))/2);
    }
    static long requireSpace(Context c,long need)throws IOException{
        long limit=budget(c);
        if(limit==0||need<0||need>limit)throw new IOException("文件过大或存储不足，请为缓存和保存预留两份空间");
        return limit;
    }
    static File folder(Context c){return new File(c.getCacheDir(),"outgoing");}
    static void clear(Context c){
        File[] files=folder(c).listFiles();
        if(files!=null) for(File f:files) f.delete();
    }
    static String prepareText(Context c,String text)throws IOException{
        if(text.isEmpty()||text.length()>65536)throw new IOException("请将较长的文字保存为文件后分享");
        byte[] bytes=text.getBytes("UTF-8");
        requireSpace(c,bytes.length);
        clear(c);folder(c).mkdirs();
        File f=new File(folder(c),"分享的文本.txt");
        try(OutputStream out=new FileOutputStream(f)){out.write(bytes);}
        return " "+quote(f.getAbsolutePath());
    }
    static String prepare(Context c,ArrayList<Uri> uris) throws Exception {
        if(uris==null||uris.isEmpty()||uris.size()>100)throw new IOException("请选择 1 至 100 个文件");
        clear(c);
        File dir=folder(c); dir.mkdirs();
        StringBuilder args=new StringBuilder();
        ContentResolver cr=c.getContentResolver();
        long remaining=requireSpace(c,0);
        int i=0;
        for(Uri uri:uris){
            i++;
            if(!"content".equals(uri.getScheme()))throw new IOException("请通过系统文件选择器分享");
            String name="文件-"+i+".bin";
            try(Cursor q=cr.query(uri,new String[]{OpenableColumns.DISPLAY_NAME,OpenableColumns.SIZE},null,null,null)){
                if(q!=null && q.moveToFirst()){
                    if(!q.isNull(0))name=safe(q.getString(0));
                    if(q.getColumnCount()>1&&!q.isNull(1)&&q.getLong(1)>remaining)
                        throw new IOException("所选文件过大或存储不足");
                }
            }
            File f=new File(dir,name);
            for(int n=2;f.exists();n++) f=new File(dir,n+"-"+name);
            try(InputStream in=cr.openInputStream(uri);OutputStream out=new FileOutputStream(f)){
                if(in==null)throw new IOException("无法读取所选文件");
                byte[] buf=new byte[131072];
                for(int n;(n=in.read(buf))!=-1;){
                    if(Transfer.cancelled)throw new IOException("取消");
                    remaining-=n;
                    if(remaining<0)throw new IOException("所选文件过大或存储不足");
                    out.write(buf,0,n);
                }
            }
            args.append(" ").append(quote(f.getAbsolutePath()));
        }
        return args.toString();
    }
    static String save(Context c,JSONArray paths) throws Exception {
        String last="";
        for(int i=0;i<paths.length();i++){
            String path=paths.getString(i);
            if(!path.startsWith("inbox/")||path.substring(6).contains("/")||
                    path.equals("inbox/..")||path.equals("inbox/.")) throw new IOException("请发送普通文件");
            last=safe(path.substring(6));
            String mime=MimeTypeMap.getSingleton().getMimeTypeFromExtension(last.substring(last.lastIndexOf('.')+1).toLowerCase(Locale.ROOT));
            boolean photo=mime!=null && (mime.startsWith("image/")||mime.startsWith("video/"));
            ContentValues v=new ContentValues();
            v.put(MediaStore.MediaColumns.DISPLAY_NAME,last);
            v.put(MediaStore.MediaColumns.MIME_TYPE,mime==null?"application/octet-stream":mime);
            v.put(MediaStore.MediaColumns.RELATIVE_PATH,photo?"Pictures/AirDrop":"Download/AirDrop");
            v.put(MediaStore.MediaColumns.IS_PENDING,1);
            ContentResolver cr=c.getContentResolver();
            Uri target=photo?(mime.startsWith("video/")?MediaStore.Video.Media.EXTERNAL_CONTENT_URI:MediaStore.Images.Media.EXTERNAL_CONTENT_URI):MediaStore.Downloads.EXTERNAL_CONTENT_URI;
            Uri item=cr.insert(target,v);
            if(item==null)throw new IOException("无法写入公共目录");
            try{
                String q=quote(path);
                Process p=new ProcessBuilder("su","-M","-c","cd "+Root.DIR+" && test -f "+q+" && test ! -L "+q+" && exec cat "+q).start();
                try(InputStream in=p.getInputStream();OutputStream out=cr.openOutputStream(item)){ copy(in,out); }
                if(p.waitFor()!=0)throw new IOException("读取接收文件失败");
                v.clear();v.put(MediaStore.MediaColumns.IS_PENDING,0);
                if(cr.update(item,v,null,null)!=1) throw new IOException("保存失败");
            }catch(Exception e){cr.delete(item,null,null);throw e;}
            Root.run("rm -f "+quote(path));
        }
        return paths.length()==1?last:paths.length()+" 个文件";
    }
}
