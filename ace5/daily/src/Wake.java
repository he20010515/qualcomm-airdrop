package home.ace.drop;
import android.bluetooth.*;
import android.bluetooth.le.*;
import android.content.Context;
import java.io.IOException;
import java.util.concurrent.*;
final class Wake extends AdvertiseCallback {
    BluetoothLeAdvertiser advertiser;
    final CountDownLatch started=new CountDownLatch(1);
    int error=-1;
    void start(Context c) throws Exception {
        BluetoothAdapter a=c.getSystemService(BluetoothManager.class).getAdapter();
        if(a==null||!a.isEnabled()||(advertiser=a.getBluetoothLeAdvertiser())==null)
            throw new IOException("请打开蓝牙后重试");
        byte[] body=new byte[20]; body[0]=5;body[1]=18;body[10]=1;
        AdvertiseSettings options=new AdvertiseSettings.Builder().setAdvertiseMode(2).setTxPowerLevel(3)
                .setConnectable(false).setTimeout(60000).build();
        advertiser.startAdvertising(options,new AdvertiseData.Builder().addManufacturerData(0x004c,body).build(),this);
        if(!started.await(4,TimeUnit.SECONDS)||error!=0)throw new IOException("无法开启蓝牙广播 "+error);
    }
    public void onStartSuccess(AdvertiseSettings settings){error=0;started.countDown();}
    public void onStartFailure(int e){error=e;started.countDown();}
    void stop(){try{if(advertiser!=null)advertiser.stopAdvertising(this);}catch(Exception ignored){}}
}
