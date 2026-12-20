package home.ace.drop;

import android.app.*;
import android.content.*;
import android.net.Uri;
import android.os.*;
import java.lang.Process;
import android.service.quicksettings.TileService;
import android.text.format.Formatter;
import android.util.Log;
import java.io.*;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import org.json.JSONObject;

public final class Transfer extends Service {
    static volatile boolean automatic,active,cancelled,receiving,busy,choosing,maintenance;
    static volatile String status="待命",detail="未向附近设备广播",ask="",ticket="";
    static String browseId=""; // Main thread only. Acknowledges a share accepted by this service.
    static volatile long until,done,total;
    static final Map<String,String> peers=new ConcurrentHashMap<>();
    static final String NAME=Device.NAME;
    private static final String RUN="session", ALERT="incoming", RESULT="receipt";
    private static final int FORE=100, ASK=101, END=102;
    private final Handler h=new Handler(Looper.getMainLooper());
    private NotificationManager nm;
    private PowerManager.WakeLock lock;
    private volatile Process job;
    private volatile String choice="",replyId="";
    private volatile boolean hide;
    private volatile long lastEvent;
    private final Wake ble=new Wake();
    private String files;
    private long lastUpdate,lastTick,rateTime,rateBytes;
    private String speed="";
    private static long now(){return SystemClock.elapsedRealtime();}
    static String summary(){
        if(until>0 && !cancelled && !busy && ticket.isEmpty()) {
            long left=Math.max(0,(until-now()+999)/1000);
            return String.format(Locale.ROOT,(automatic?"自动可见":"所有人")+" · %02d:%02d",left/60,left%60);
        }
        return status;
    }
    static void channels(Context c){
        NotificationManager m=c.getSystemService(NotificationManager.class);
        m.createNotificationChannel(new NotificationChannel(RUN,"运行与进度",NotificationManager.IMPORTANCE_LOW));
        m.createNotificationChannel(new NotificationChannel(ALERT,"收件确认",NotificationManager.IMPORTANCE_HIGH));
        m.createNotificationChannel(new NotificationChannel(RESULT,"传输结果",NotificationManager.IMPORTANCE_DEFAULT));
    }
    static void command(Context c,String action){
        Intent i=new Intent(c,Transfer.class).setAction(action);
        if("receive".equals(action)||"nearby".equals(action))c.startForegroundService(i);else c.startService(i);
    }
    static void share(Context c,ArrayList<Uri> u,String text,String id){
        Intent i=new Intent(c,Transfer.class).setAction("browse").putParcelableArrayListExtra("items",u);
        i.putExtra("request",id);
        if(u.isEmpty())i.putExtra("text",text);
        else{
            ClipData data=ClipData.newRawUri("file",u.get(0));
            for(int j=1;j<u.size();j++) data.addItem(new ClipData.Item(u.get(j)));
            i.setClipData(data);i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        }
        c.startForegroundService(i);
    }
    @Override public IBinder onBind(Intent i){return null;}
    public void onCreate(){
        super.onCreate();channels(this);nm=getSystemService(NotificationManager.class);
    }
    PendingIntent tap(){
        return PendingIntent.getActivity(this,3,new Intent(this,Main.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK|Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT|PendingIntent.FLAG_IMMUTABLE);
    }
    Notification.Action button(String label,String action){
        PendingIntent p=PendingIntent.getService(this,0,new Intent(this,Transfer.class).setAction(action),
                PendingIntent.FLAG_IMMUTABLE|PendingIntent.FLAG_UPDATE_CURRENT);
        return new Notification.Action.Builder(null,label,p).setAuthenticationRequired(action.startsWith("yes")).build();
    }
    Notification.Builder card(String channel,String title,String message){
        return new Notification.Builder(this,channel).setSmallIcon(R.drawable.drop).setColor(0xff1467ce)
            .setVisibility(Notification.VISIBILITY_PRIVATE).setContentTitle(title).setContentText(message)
            .setStyle(new Notification.BigTextStyle().bigText(message)).setContentIntent(tap()).setShowWhen(false);
    }
    Notification current(){
        Notification.Builder b=card(RUN,summary(),detail).setOnlyAlertOnce(true).setOngoing(true);
        if(busy) b.setProgress(100,percent(),total==0);
        if(!cancelled&&!maintenance)b.addAction(button(busy?"取消传输":"关闭","cancel"));
        return b.build();
    }
    static int percent(){return total>0?(int)Math.min(100,100.0*done/total):0;}
    void refresh(){
        if(active) nm.notify(FORE,current());
        TileService.requestListeningState(this,new ComponentName(this,DropTile.class));
    }
    void show(String s,String d){status=s;detail=d;refresh();}
    void receipt(String title,String body){
        nm.notify(END,card(RESULT,title,body).setAutoCancel(true).build());
    }
    private void clearAsk(){
        ticket="";ask="";replyId="";nm.cancel(ASK);
    }
    private synchronized void answer(String action){
        if(action.startsWith("yes:") && getSystemService(KeyguardManager.class).isDeviceLocked())return;
        String[] parts=action.split(":",2);
        if(parts.length!=2||!parts[1].equals(ticket)||ticket.isEmpty()) return;
        // Reserve the receiver until the native accepted/failed event arrives.
        if("yes".equals(parts[0])){busy=true;lastEvent=now();}
        write(("yes".equals(parts[0])?"y ":"n ")+replyId);
        clearAsk();
    }
    private synchronized void yieldForShare(){
        // Recheck under the same lock as ask/answer. Never preempt a user decision.
        if(cancelled||maintenance||busy||!ticket.isEmpty())return;
        if(!receiving&&(!choosing||!choice.isEmpty()))return;
        cancelled=true;choosing=false;until=0;
        killJob();show("正在切换到发送","即将查找附近设备");
    }
    private void write(String text){
        try{Process p=job;if(p!=null){p.getOutputStream().write((text+"\n").getBytes("UTF-8"));p.getOutputStream().flush();}}
        catch(IOException e){Log.w("AceDrop","接收进程已结束");}
    }
    private void killJob(){
        Process p=job;
        if(p!=null)new Thread(()->{
            try{if(p==job && p.isAlive()) Root.run("sh radio.sh kill");}catch(Exception ignored){}
        }).start();
    }
    private final Runnable tick=new Runnable(){
        public void run(){
            if(!active)return;
            if(until>0 && now()>=until && !hide){hide=true;write("hide");}
            // ColorOS may freeze the app while native I/O is still moving.
            // Let queued updates drain before considering the receiver stalled.
            long current=now();
            if(current-lastTick>5000)lastEvent=current;
            lastTick=current;
            if(receiving && busy && !cancelled && current-lastEvent>120000){
                cancelled=true;killJob();receipt("传输超时","两分钟没有进度，请重新投送");
            }
            if(until>0 && !cancelled && !busy)refresh();
            h.postDelayed(this,1000);
        }
    };
    @Override public int onStartCommand(Intent i,int flags,int id){
        String a=i==null?"":i.getAction();
        if(active){
            if(maintenance)return START_NOT_STICKY;
            if(a.startsWith("yes:")||a.startsWith("no:"))answer(a);
            else if("yieldForShare".equals(a))yieldForShare();
            else if(a.startsWith("pick:")&&choosing&&!cancelled&&browseId.equals(i.getStringExtra("request"))
                    &&peers.containsKey(a.substring(5))&&choice.isEmpty()){
                choice=a.substring(5);choosing=false;show("正在连接接收设备",Files.safe(peers.get(choice)));killJob();
            }else if("hide".equals(a)&&busy&&receiving){
                hide=true;write("hide");
            }else if("cancel".equals(a)||"hide".equals(a)){
                cancelled=true;clearAsk();killJob();show("正在关闭","释放投送接口");
            }
            return START_NOT_STICKY;
        }
        maintenance="prepare".equals(a)||"stock".equals(a);
        automatic="nearby".equals(a)&&Standby.enabled(this);
        if(!maintenance&&!automatic&&!"browse".equals(a)&&!"receive".equals(a)){stopSelf();return START_NOT_STICKY;}
        if("browse".equals(a))browseId=i.getStringExtra("request");
        active=true;receiving=automatic||"receive".equals(a);cancelled=busy=choosing=hide=false;
        choice="";peers.clear();until=total=done=0;
        status="准备隔空投送";detail="正在检查 Wi-Fi 与蓝牙";
        startForeground(FORE,current());
        nm.cancel(END);
        lock=getSystemService(PowerManager.class).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK,"AceDrop:session");
        lock.acquire(7200000);
        h.post(tick);
        ArrayList<Uri> uris=i.getParcelableArrayListExtra("items",Uri.class);
        new Thread(()->{if(maintenance)configure(a);else work(uris,i.getStringExtra("text"));},"transfer").start();
        return START_NOT_STICKY;
    }
    private void configure(String action){
        boolean enable="prepare".equals(action);
        try{
            show(enable?"正在准备快速模式":"正在恢复原厂驱动","请稍候，Wi-Fi 可能短暂重连");
            Root.check();
            if(!enable)Standby.disable(this);
            Root.run("sh radio.sh "+(enable?"prepare":"stock"));
            show(enable?"快速模式已就绪":"已恢复原厂驱动",enable?"开机自动准备，当前未广播":"开机准备已停用");
        }catch(Exception e){
            show("切换未完成",error(e));
        }finally{
            h.post(()->{
                active=maintenance=false;h.removeCallbacks(tick);
                if(lock.isHeld())lock.release();
                stopForeground(STOP_FOREGROUND_REMOVE);refresh();stopSelf();
            });
        }
    }
    private void check()throws IOException{if(cancelled)throw new IOException("已取消");}
    private void work(ArrayList<Uri> uris,String text){
        String result="待命",info="接收已关闭";
        boolean started=false;
        try{
            Root.check();check();
            if(!receiving){
                show("准备发送","正在读取所选文件");
                files=text==null?Files.prepare(this,uris):Files.prepareText(this,text);check();
            }
            long budget=receiving?Files.requireSpace(this,0):0;
            show("正在准备无线连接","保留当前网络，正在启动直连接口");
            String ap=automatic?Standby.home(this):"";
            if(automatic&&!ap.matches("[0-9a-f]{64}"))throw new IOException("智能待命已关闭");
            started=true;
            Root.run("sh radio.sh start "+android.os.Process.myPid()+" "+ap);
            check();
            String opts=" --iface awdl0 --name "+Files.quote(NAME);
            if(receiving){
                runJob("receive"+opts+" --dir inbox --reannounce 1","export OWLY_RECEIVE_MAX="+budget+" OWLY_VISIBLE_SECONDS="+(automatic?45:600)+"; ");
            }else{
                show("正在发现附近设备","请让对方解锁，打开隔空投送并选择「所有人」");
                ble.start(this);choosing=true;
                runJob("browse"+opts+" --no-ble --seconds 30","");
                check();
                long end=now()+25000;
                while(choice.isEmpty()&&!peers.isEmpty()&&now()<end&&!cancelled)Thread.sleep(150);
                check();choosing=false;
                if(choice.isEmpty())throw new IOException(peers.isEmpty()?"未找到接收设备，请开启「所有人」后重试":"未选择接收设备");
                String who=peers.get(choice);
                show("等待对方接受",Files.safe(who));
                runJob("send"+opts+" --no-ble --mac "+choice+" --seconds 30 -- "+files,
                        "export OWLY_PEER="+Files.quote(who)+"; ");
                result="已发送";info=Files.safe(who);receipt(result,info);
            }
        }catch(Exception e){
            result=cancelled?"已关闭":"投送未完成";
            info=cancelled?"已停止本次投送":error(e);
            if(!cancelled)receipt(result,info);
        }finally{
            ble.stop();clearAsk();busy=choosing=false;until=0;job=null;
            Files.clear(this);
            if(started){
                show("正在关闭投送","交还无线链路控制权");
                try{Root.run("sh radio.sh stop");}
                catch(Exception e){result="请检查 Wi-Fi";info=error(e);receipt(result,info);}
            }
            String s=result,d=info;
            h.post(()->{
                Standby.pause(cancelled||!automatic);automatic=false;status=s;detail=d;active=false;peers.clear();h.removeCallbacks(tick);
                if(lock.isHeld())lock.release();
                stopForeground(STOP_FOREGROUND_REMOVE);refresh();stopSelf();
            });
        }
    }
    static String error(Exception e){
        String s=e.getMessage();if(s==null)s=e.toString();
        Log.w("AceDrop",s);return s.length()>180?s.substring(s.length()-180):s;
    }
    private void runJob(String args,String env)throws Exception{
        check();
        boolean browse=args.startsWith("browse"),send=args.startsWith("send"),delivered=false;
        Process p=Root.open(env+"exec sh radio.sh job "+args);
        job=p;
        if(cancelled || (browse&&!choice.isEmpty()))killJob();
        String last="";
        try(BufferedReader r=Root.reader(p)){
            String line;
            while((line=r.readLine())!=null){
                if(cancelled)continue;
                if(line.startsWith("@ace ")){
                    event(new JSONObject(line.substring(5)));
                }else if(line.equals("delivered"))delivered=true;
                else if(line.equals("declined"))last="对方拒绝了请求";
                else if(!line.isEmpty()&&!line.endsWith(" bytes"))last=line;
            }
            int rc=p.waitFor();
            check();
            if(receiving && rc!=0)throw new IOException("无线连接发生变化或接收服务中断，请检查网络后重试");
            if((rc!=0&&!(browse&&!choice.isEmpty()))||(send&&!delivered))
                throw new IOException(last.isEmpty()?"无线连接已关闭":last);
        }finally{
            job=null;
            if(p.isAlive())Root.run("sh radio.sh kill");
        }
    }
    private void event(JSONObject o)throws Exception{
        String e=o.getString("event");lastEvent=now();
        switch(e){
        case "ready":
            until=now()+(automatic?45000:600000);
            show("接收已开启",NAME+" · 等待对方发送");break;
        case "peer":
            String m=o.getString("mac"),name=o.getString("name");
            if(!m.matches("([0-9a-f]{2}:){5}[0-9a-f]{2}")||m.equals("02:17:f2:60:00:03")
                    ||name.length()>160||name.trim().isEmpty()||name.indexOf(0)>=0)break;
            peers.putIfAbsent(m,name);
            if(choosing)show("选择接收设备","已发现 "+peers.size()+" 台 · 点下方设备发送");
            break;
        case "ask":
            synchronized(this){
                if(cancelled)break;
                total=o.optLong("total");done=0;
                replyId=o.getString("id");
                try{Files.requireSpace(this,total);}
                catch(IOException full){
                    write("n "+replyId);clearAsk();receipt("无法接收",full.getMessage());break;
                }
                ask=Files.safe(o.optString("name"))+" 想发送 "+Files.safe(o.optString("file"))+
                    (o.optInt("count")>1?" 等 "+o.optInt("count")+" 项":"")+
                    (total>0?" · "+Formatter.formatFileSize(this,total):"");
                ticket=UUID.randomUUID().toString();
                show("等待确认",ask);
                nm.notify(ASK,card(ALERT,"接收隔空投送？",ask).setCategory(Notification.CATEGORY_EVENT)
                    .setTimeoutAfter(14000).addAction(button("拒绝","no:"+ticket))
                    .addAction(button("接受","yes:"+ticket)).build());
            }
            break;
        case "accepted":
            clearAsk();busy=true;done=lastUpdate=rateTime=rateBytes=0;speed="";
            show(receiving?"正在接收":"正在发送","传输已开始");break;
        case "progress":
            if(!busy)break;
            done=o.getLong("bytes");total=o.optLong("total",total);
            // Outbound progress counts archive bytes queued to TLS. Ignore the
            // initial socket fill. Only delivery confirms a completed upload.
            long sample=now();
            if(rateTime==0||done<rateBytes){
                rateTime=sample;rateBytes=done;speed="";
            }else if(sample-rateTime>=2500){
                long bps=(done-rateBytes)*1000L/(sample-rateTime);
                speed=" · 约 "+Formatter.formatFileSize(this,bps)+"/s";
                rateTime=sample;rateBytes=done;
            }
            boolean awaiting=!receiving&&total>0&&done>=total;
            if(sample-lastUpdate>350||awaiting){
                detail=Formatter.formatFileSize(this,done)+(total>0?" / "+Formatter.formatFileSize(this,total):"")
                    +(awaiting?" · 等待对方确认完成":speed);
                lastUpdate=sample;refresh();
            }
            break;
        case "received":
            clearAsk();
            show("正在保存","写入相册或下载目录");
            String saved=Files.save(this,o.getJSONArray("paths"));
            busy=false;
            receipt("已收到",saved+" · AirDrop");
            show("已收到",saved+" · 已保存");break;
        case "withdrawn":busy=false;clearAsk();show("接收已开启","上个请求已结束，等待新的投送");break;
        case "failed":
            busy=false;clearAsk();receipt("接收未完成",o.optString("reason"));
            show("接收已开启","等待新的投送");break;
        case "hidden":
            until=0;clearAsk();
            if(busy)show("正在接收","已停止接收新请求");break;
        default:break;
        }
    }
    @Override public void onDestroy(){
        h.removeCallbacks(tick);
        if(lock!=null&&lock.isHeld())lock.release();
        if(active){cancelled=true;killJob();}
        super.onDestroy();
    }
}
