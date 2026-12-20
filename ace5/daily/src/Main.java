package home.ace.drop;
import android.Manifest;
import android.app.*;
import android.app.StatusBarManager;
import android.content.*;
import android.graphics.*;
import android.graphics.drawable.*;
import android.net.Uri;
import android.os.*;
import android.view.*;
import android.widget.*;
import java.util.*;

public final class Main extends Activity {
    final Handler h=new Handler(Looper.getMainLooper());
    final ArrayList<Uri> inputs=new ArrayList<>();
    LinearLayout actions;
    TextView title,sub;
    ProgressBar bar;
    String last="",request="",problem="",sharedText="";
    long retryAt;
    boolean pending(){return !request.isEmpty();}
    void resetShare(){
        request=problem=sharedText=last="";inputs.clear();retryAt=0;
    }
    static final int INK=0xff122344, BLUE=0xff175bd8, DIM=0xff50617a;
    static final String[] PERMS={Manifest.permission.POST_NOTIFICATIONS,Manifest.permission.BLUETOOTH_CONNECT,Manifest.permission.BLUETOOTH_ADVERTISE};
    int dp(int i){return Math.round(getResources().getDisplayMetrics().density*i);}
    TextView text(LinearLayout parent,String label,int size,int color,boolean bold){
        TextView t=new TextView(this); t.setText(label);t.setTextColor(color);t.setTextSize(size);
        if(bold)t.setTypeface(Typeface.DEFAULT_BOLD);
        t.setPadding(0,dp(6),0,dp(6));parent.addView(t);return t;
    }
    void button(String label,boolean primary,Runnable run){
        TextView t=text(actions,label,17,primary?Color.WHITE:BLUE,true);
        t.setPadding(dp(14),dp(16),dp(14),dp(16));t.setGravity(Gravity.CENTER);
        GradientDrawable bg=new GradientDrawable();bg.setCornerRadius(dp(18));bg.setColor(primary?BLUE:0xffe2ebff);
        t.setBackground(new RippleDrawable(android.content.res.ColorStateList.valueOf(0x22111a33),bg,null));
        LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(-1,-2);lp.topMargin=dp(12);t.setLayoutParams(lp);
        t.setOnClickListener(v->run.run());
    }
    boolean permitted(){for(String p:PERMS)if(checkSelfPermission(p)!=0)return false;return true;}
    @Override protected void onCreate(Bundle b){
        super.onCreate(b);
        getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR | View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR);
        ScrollView scroll=new ScrollView(this);scroll.setBackgroundColor(0xfff6f8ff);
        LinearLayout body=new LinearLayout(this);body.setOrientation(LinearLayout.VERTICAL);
        body.setPadding(dp(24),dp(66),dp(24),dp(50));scroll.addView(body);setContentView(scroll);
        text(body,"隔空投送",32,INK,true);
        text(body,Transfer.NAME,16,DIM,false);
        ImageView icon=new ImageView(this);icon.setImageResource(R.drawable.drop);icon.setColorFilter(BLUE);
        icon.setPadding(0,dp(22),0,dp(22));body.addView(icon,new LinearLayout.LayoutParams(-1,dp(140)));
        title=text(body,"",22,INK,true);sub=text(body,"",16,DIM,false);
        bar=new ProgressBar(this,null,android.R.attr.progressBarStyleHorizontal);body.addView(bar,new LinearLayout.LayoutParams(-1,dp(18)));
        actions=new LinearLayout(this);actions.setOrientation(LinearLayout.VERTICAL);body.addView(actions);
        TextView info=text(body,"接收的照片与视频保存在相册，其他文件保存在下载目录的 AirDrop 文件夹。快速模式保留当前 Wi-Fi 连接。",14,DIM,false);
        info.setPadding(0,dp(32),0,dp(12));
        if(b==null){
            if(isShare(getIntent()))read(getIntent());
        }else{
            ArrayList<Uri> saved=b.getParcelableArrayList("items",Uri.class);
            if(saved!=null)inputs.addAll(saved);
            request=b.getString("request","");problem=b.getString("problem","");
            sharedText=b.getString("text","");
        }
        if(!permitted())requestPermissions(PERMS,2);
        else if(Standby.enabled(this)&&Standby.state.isEmpty())Standby.resume(this);
    }
    @Override public void onSaveInstanceState(Bundle b){
        super.onSaveInstanceState(b);b.putParcelableArrayList("items",inputs);
        b.putString("request",request);b.putString("problem",problem);b.putString("text",sharedText);
    }
    boolean isShare(Intent i){
        return Intent.ACTION_SEND.equals(i.getAction())||Intent.ACTION_SEND_MULTIPLE.equals(i.getAction());
    }
    @Override protected void onNewIntent(Intent i){
        super.onNewIntent(i);
        if(isShare(i)){setIntent(i);read(i);}
    }
    void read(Intent i){
        resetShare();
        try{
            ClipData clip=i.getClipData();
            if(clip!=null)for(int j=0;j<clip.getItemCount();j++){
                Uri uri=clip.getItemAt(j).getUri();
                if(uri!=null)inputs.add(uri);
            }
            if(inputs.isEmpty()&&i.getData()!=null)inputs.add(i.getData());
            if(inputs.isEmpty()&&Intent.ACTION_SEND.equals(i.getAction())){
                Uri uri=i.getParcelableExtra(Intent.EXTRA_STREAM,Uri.class);if(uri!=null)inputs.add(uri);
            }
            if(inputs.isEmpty()&&Intent.ACTION_SEND_MULTIPLE.equals(i.getAction())){
                ArrayList<Uri> items=i.getParcelableArrayListExtra(Intent.EXTRA_STREAM,Uri.class);if(items!=null)inputs.addAll(items);
            }
            if(inputs.size()>100){problem="一次最多选择 100 个文件";return;}
            for(Uri u:inputs)if(u==null||!"content".equals(u.getScheme()))throw new IllegalArgumentException();
            if(inputs.isEmpty()){
                if(!Intent.ACTION_SEND.equals(i.getAction())||i.hasExtra(Intent.EXTRA_STREAM))throw new IllegalArgumentException();
                CharSequence t=i.getCharSequenceExtra(Intent.EXTRA_TEXT);
                if(t==null&&clip!=null&&clip.getItemCount()==1)t=clip.getItemAt(0).getText();
                if(t==null||t.length()==0)throw new IllegalArgumentException();
                if(t.length()>65536){problem="请将较长的文字保存为文件后分享";return;}
                sharedText=t.toString();
            }
            request=UUID.randomUUID().toString();
        }catch(RuntimeException e){resetShare();problem="未取得可读取的文件，请重新选择";}
    }
    void advanceShare(){
        if(!pending())return;
        // Do not lose an intent if standby wins the race to start the service.
        if(request.equals(Transfer.browseId)){resetShare();return;}
        if(!permitted()||Transfer.maintenance||Transfer.busy||!Transfer.ticket.isEmpty()||Transfer.cancelled&&Transfer.active)return;
        long now=SystemClock.elapsedRealtime();
        if(now<retryAt)return;
        retryAt=now+1000;
        try{
            if(Transfer.active){
                if(Transfer.receiving||Transfer.choosing)Transfer.command(this,"yieldForShare");
            }else{
                Standby.pause(false);
                Transfer.share(this,new ArrayList<>(inputs),sharedText.isEmpty()?null:sharedText,request);
            }
        }catch(RuntimeException e){resetShare();problem="无法读取分享内容，请重新选择文件";}
    }
    void pick(){
        Intent i=new Intent(Intent.ACTION_OPEN_DOCUMENT).setType("*/*").addCategory(Intent.CATEGORY_OPENABLE);
        i.putExtra(Intent.EXTRA_ALLOW_MULTIPLE,true); startActivityForResult(i,1);
    }
    protected void onActivityResult(int req,int res,Intent i){if(req==1&&res==RESULT_OK&&i!=null)read(i);}
    void addTile(){
        getSystemService(StatusBarManager.class).requestAddTileService(new ComponentName(this,DropTile.class),
            "隔空投送",Icon.createWithResource(this,R.drawable.drop),getMainExecutor(),
            result->Toast.makeText(this,result==2?"磁贴已添加":"可在控制中心编辑磁贴",Toast.LENGTH_SHORT).show());
    }
    void nearby(){
        if(Standby.enabled(this)){
            new AlertDialog.Builder(this).setTitle("智能待命")
                .setMessage(Standby.state+"。关闭后忘记指定的接入点，仍可手动接收。")
                .setPositiveButton("停用并忘记", (d,w)->Standby.disable(this))
                .setNegativeButton("返回",null).show();
            return;
        }
        new AlertDialog.Builder(this).setTitle("在当前 Wi-Fi 下智能待命？")
            .setMessage("仅在当前接入点下，附近有设备发出隔空投送信号时，自动对所有人可见 45 秒。锁屏时也会尝试唤醒。蓝牙信号不能证明身份，每次收件都需要解锁确认。\n\n持续低功耗扫描，开机后恢复。本机保存接入点摘要，不保存蓝牙设备列表。可在通知中停用。")
            .setPositiveButton("开启待命",(d,w)->{
                if(checkSelfPermission(Manifest.permission.BLUETOOTH_SCAN)!=0)
                    requestPermissions(new String[]{Manifest.permission.BLUETOOTH_SCAN},3);
                else bindHome();
            }).setNegativeButton("取消",null).show();
    }
    @Override public void onRequestPermissionsResult(int request,String[] names,int[] results){
        super.onRequestPermissionsResult(request,names,results);
        if(request==3&&results.length>0&&results[0]==0)bindHome();
    }
    void bindHome(){
        new Thread(()->{
            try{
                String ap=Root.run("sh resident.sh home");
                runOnUiThread(()->{
                    if(!isDestroyed()&&!isFinishing()&&ap.matches("[0-9a-f]{64}"))Standby.enable(this,ap);
                });
            }catch(Exception e){
                runOnUiThread(()->Toast.makeText(this,Transfer.error(e),Toast.LENGTH_LONG).show());
            }
        }).start();
    }
    void render(){
        advanceShare();
        boolean active=Transfer.active;
        boolean smart=Standby.enabled(this);
        boolean waiting=pending()&&active&&(Transfer.busy||Transfer.maintenance||!Transfer.ticket.isEmpty()
                ||(!Transfer.receiving&&!Transfer.choosing&&!Transfer.cancelled));
        boolean switching=pending()&&!waiting;
        String what=sharedText.isEmpty()?inputs.size()+" 个文件":"分享的文本.txt";
        title.setText(switching?"正在准备发送":!active&&!problem.isEmpty()?"无法分享":Transfer.summary());
        if(switching)sub.setText(what+" · "+(permitted()?"即将查找附近设备":"请先允许蓝牙和通知"));
        else if(!active&&!problem.isEmpty())sub.setText(problem);
        else sub.setText((!active&&smart&&Transfer.status.equals("待命")?Standby.state:Transfer.detail)
            +(waiting?"\n待发送 "+what+"，当前任务结束后查找设备":""));
        bar.setVisibility(Transfer.busy?View.VISIBLE:View.GONE);bar.setIndeterminate(Transfer.total==0);bar.setProgress(Transfer.percent());
        String key=request+"|"+problem+"|"+switching+"|"+Transfer.browseId+"|"+Transfer.receiving+"|"+smart+"|"+active+"|"+Transfer.choosing+"|"+Transfer.peers.size()+"|"+Transfer.ticket+"|"+inputs.size()+"|"+permitted()+"|"+Transfer.busy+"|"+Transfer.cancelled;
        if(last.equals(key))return;last=key;actions.removeAllViews();
        if(active&&!problem.isEmpty())text(actions,problem,16,DIM,false);
        if(switching){
            if(!permitted())button("允许蓝牙和通知",true,()->requestPermissions(PERMS,2));
            button("取消本次分享",false,this::resetShare);
        }else if(active){
            String ticket=Transfer.ticket;
            if(!ticket.isEmpty()){
                button("接受",true,()->Transfer.command(this,"yes:"+ticket));
                button("拒绝",false,()->Transfer.command(this,"no:"+ticket));
            }
            if(Transfer.choosing)for(Map.Entry<String,String> entry:new TreeMap<>(Transfer.peers).entrySet()){
                String mac=entry.getKey();
                String id=Transfer.browseId;
                button(Files.safe(entry.getValue())+"    ·    "+mac.substring(12),true,()->startService(
                    new Intent(this,Transfer.class).setAction("pick:"+mac).putExtra("request",id)));
            }
            if(waiting)button("取消待发送内容",false,this::resetShare);
            else if(Transfer.receiving&&!Transfer.busy&&ticket.isEmpty()&&!Transfer.cancelled)
                button("选择文件发送",true,this::pick);
            if(!Transfer.cancelled&&!Transfer.maintenance)button(Transfer.busy?"取消传输":Transfer.receiving?"关闭接收":"取消发送",false,()->Transfer.command(this,"cancel"));
        }else if(!permitted()){
            button("允许蓝牙和通知",true,()->requestPermissions(PERMS,2));
        }else if(!problem.isEmpty()){
            button("重新选择文件",true,this::pick);
            button("取消",false,this::resetShare);
        }else{
            button("所有人可见 10 分钟",true,()->Transfer.command(this,"receive"));
            button("选择文件发送",false,this::pick);
            button(smart?"智能待命 · 已开启":"智能待命 · 未开启",false,this::nearby);
            button("快速模式设置",false,()->new AlertDialog.Builder(this)
                .setTitle("快速模式")
                .setMessage("准备后，开关投送无需重连 Wi-Fi。下次开机时会自动准备。首次准备和恢复原厂会短暂断网。恢复原厂也会关闭自动准备和智能待命。")
                .setPositiveButton("准备快速模式",(d,w)->Transfer.command(this,"prepare"))
                .setNegativeButton("恢复原厂驱动",(d,w)->Transfer.command(this,"stock"))
                .setNeutralButton("取消",null).show());
            button("添加到控制中心",false,this::addTile);
        }
    }
    final Runnable poll=new Runnable(){public void run(){render();h.postDelayed(this,350);}};
    protected void onResume(){super.onResume();last="";poll.run();}
    protected void onPause(){h.removeCallbacks(poll);super.onPause();}
}
