package home.ace.drop;

import android.Manifest;
import android.app.*;
import android.bluetooth.*;
import android.bluetooth.le.*;
import android.content.*;
import android.net.*;
import android.os.*;
import java.util.Collections;

public final class Standby extends Service {
    private static final String KEY="home", CHANNEL="nearby";
    private static final int ID=106;
    private static final NearbyGate gate=new NearbyGate();
    private BluetoothLeScanner scanner;
    private boolean listening,checking,closed;
    private int generation;
    private final Handler h=new Handler(Looper.getMainLooper());
    static volatile String state="";
    static SharedPreferences prefs(Context c){return c.getSharedPreferences("nearby",MODE_PRIVATE);}
    static String home(Context c){return prefs(c).getString(KEY,"");}
    static boolean enabled(Context c){return !home(c).isEmpty();}
    static void pause(boolean manual){gate.pause(SystemClock.elapsedRealtime(),manual);}
    static void enable(Context c,String ap){
        if(!ap.matches("[a-f0-9]{64}"))throw new IllegalArgumentException("当前接入点不可用");
        prefs(c).edit().putString(KEY,ap).apply();
        resume(c);
    }
    static void resume(Context c){
        if(!enabled(c))return;
        try{c.startForegroundService(new Intent(c,Standby.class));}
        catch(RuntimeException e){state="待命未启动，请重新开启";}
    }
    static void disable(Context c){
        prefs(c).edit().remove(KEY).apply();
        c.stopService(new Intent(c,Standby.class));
        if(Transfer.active&&Transfer.automatic)Transfer.command(c,"hide");
        state="";
    }
    private Notification notification(){
        PendingIntent show=PendingIntent.getActivity(this,4,new Intent(this,Main.class),PendingIntent.FLAG_IMMUTABLE);
        PendingIntent off=PendingIntent.getService(this,5,new Intent(this,Standby.class).setAction("off"),PendingIntent.FLAG_IMMUTABLE);
        return new Notification.Builder(this,CHANNEL).setSmallIcon(R.drawable.drop)
            .setContentTitle("隔空投送 · 智能待命").setContentText(state)
            .setContentIntent(show).setVisibility(Notification.VISIBILITY_PRIVATE)
            .setOngoing(true).setOnlyAlertOnce(true).setShowWhen(false)
            .addAction(new Notification.Action.Builder(null,"停用",off).build()).build();
    }
    private void update(String text){
        if(closed)return;
        state=text;
        getSystemService(NotificationManager.class).notify(ID,notification());
    }
    private final ScanCallback callback=new ScanCallback(){
        public void onScanFailed(int code){h.post(()->{
            stopScan();update("扫描未启动 ("+code+")，请重新开启待命");
        });}
        public void onScanResult(int type,ScanResult r){
            if(r!=null&&r.getScanRecord()!=null)h.post(()->consider(r));
        }
    };
    private void consider(ScanResult r){
        if(closed||!listening||!enabled(this)||r.getDevice()==null)return;
        ConnectivityManager cm=getSystemService(ConnectivityManager.class);
        NetworkCapabilities net=cm.getNetworkCapabilities(cm.getActiveNetwork());
        if(net==null||!net.hasTransport(NetworkCapabilities.TRANSPORT_WIFI))return;
        long now=SystemClock.elapsedRealtime();
        if(!gate.take(now,r.getRssi(),now-r.getTimestampNanos()/1000000,
                r.getScanRecord().getManufacturerSpecificData(0x4c),r.getDevice().hashCode(),checking||Transfer.active))return;
        android.util.Log.i("AceNearby","收到近距离投送信号，正在检查接入点");
        checking=true;
        int token=generation;
        String expected=home(this);
        new Thread(()->{
            String ap="";
            try{ap=Root.run("sh resident.sh home");}catch(Exception ignored){}
            boolean match=ap.equals(expected);
            h.post(()->{
                checking=false;
                if(!closed&&token==generation&&listening&&match&&!Transfer.active&&expected.equals(home(this))){
                    try{Transfer.command(this,"nearby");}
                    catch(RuntimeException e){update("唤醒失败，可手动开启接收");}
                }
            });
        },"check-home").start();
    }
    private void stopScan(){
        generation++;listening=false;
        if(scanner!=null)try{scanner.stopScan(callback);}catch(RuntimeException ignored){}
        scanner=null;
    }
    private void startScan(){
        if(closed||listening||!enabled(this))return;
        try{
            BluetoothAdapter a=getSystemService(BluetoothManager.class).getAdapter();
            if(a!=null&&a.isEnabled())scanner=a.getBluetoothLeScanner();
            if(scanner==null){update("蓝牙关闭，待命已暂停");return;}
            ScanFilter filter=new ScanFilter.Builder().setManufacturerData(0x4c,new byte[]{5,18}).build();
            ScanSettings settings=new ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_POWER).build();
            scanner.startScan(Collections.singletonList(filter),settings,callback);
            listening=true;
            update("蓝牙监听中 · 仅在指定 Wi-Fi 下自动可见 45 秒");
        }catch(RuntimeException e){stopScan();update("请检查附近设备权限和蓝牙");}
    }
    private final BroadcastReceiver bluetooth=new BroadcastReceiver(){
        public void onReceive(Context c,Intent i){
            int status=i.getIntExtra(BluetoothAdapter.EXTRA_STATE,-1);
            if(status==BluetoothAdapter.STATE_ON)startScan();
            if(status==BluetoothAdapter.STATE_TURNING_OFF||status==BluetoothAdapter.STATE_OFF){
                stopScan();update("蓝牙关闭，待命已暂停");
            }
        }
    };
    @Override public IBinder onBind(Intent i){return null;}
    @Override public void onCreate(){
        super.onCreate();
        getSystemService(NotificationManager.class).createNotificationChannel(
            new NotificationChannel(CHANNEL,"智能待命",NotificationManager.IMPORTANCE_LOW));
        registerReceiver(bluetooth,new IntentFilter(BluetoothAdapter.ACTION_STATE_CHANGED),RECEIVER_EXPORTED);
    }
    @Override public int onStartCommand(Intent intent,int flags,int id){
        if(intent!=null&&"off".equals(intent.getAction())){disable(this);return START_NOT_STICKY;}
        // Private service. USB deployment may bind the same AP after explicit opt-in.
        if(intent!=null&&"bind".equals(intent.getAction())){
            String ap=intent.getStringExtra("ap");
            if(ap!=null&&ap.matches("[a-f0-9]{64}"))prefs(this).edit().putString(KEY,ap).apply();
        }
        if(!enabled(this)||checkSelfPermission(Manifest.permission.BLUETOOTH_SCAN)!=0||
               checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT)!=0||
               checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)!=0){
            state="待命已暂停，请检查权限";stopSelf();return START_NOT_STICKY;
        }
        if(!listening)state="正在开启蓝牙监听";
        startForeground(ID,notification());
        startScan();
        return START_STICKY;
    }
    @Override public void onDestroy(){
        closed=true;stopScan();unregisterReceiver(bluetooth);
        stopForeground(STOP_FOREGROUND_REMOVE);super.onDestroy();
    }
}
