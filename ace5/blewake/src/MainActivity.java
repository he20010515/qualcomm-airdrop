package home.ace.blewake;

import android.app.Activity;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothManager;
import android.bluetooth.le.AdvertiseCallback;
import android.bluetooth.le.AdvertiseData;
import android.bluetooth.le.AdvertiseSettings;
import android.bluetooth.le.BluetoothLeAdvertiser;
import android.content.Context;
import android.graphics.Color;
import android.os.Bundle;
import android.util.Log;
import android.widget.TextView;

public final class MainActivity extends Activity {
    private static final String TAG = "BleWake";
    private BluetoothLeAdvertiser adv;
    private AdvertiseCallback cb;
    private static final byte[] PAYLOAD = new byte[]{
        0x05, 0x12,
        0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00,
        0x01,
        0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00,
        0x00
    };

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        TextView tv = new TextView(this);
        tv.setText("AirDrop BLE wake advertising");
        tv.setTextColor(Color.WHITE);
        tv.setBackgroundColor(Color.BLACK);
        tv.setTextSize(24);
        setContentView(tv);
        BluetoothManager bm = (BluetoothManager) getSystemService(Context.BLUETOOTH_SERVICE);
        BluetoothAdapter a = bm != null ? bm.getAdapter() : null;
        if (a == null || !a.isEnabled()) {
            Log.w(TAG, "BT disabled");
            tv.setText("Bluetooth disabled");
            return;
        }
        adv = a.getBluetoothLeAdvertiser();
        if (adv == null) {
            Log.w(TAG, "no BLE advertiser");
            tv.setText("No BLE advertiser");
            return;
        }
        AdvertiseSettings s = new AdvertiseSettings.Builder()
            .setAdvertiseMode(AdvertiseSettings.ADVERTISE_MODE_LOW_LATENCY)
            .setTxPowerLevel(AdvertiseSettings.ADVERTISE_TX_POWER_HIGH)
            .setConnectable(false)
            .setTimeout(0)
            .build();
        AdvertiseData d = new AdvertiseData.Builder()
            .setIncludeDeviceName(false)
            .setIncludeTxPowerLevel(false)
            .addManufacturerData(0x004C, PAYLOAD)
            .build();
        cb = new AdvertiseCallback() {
            @Override public void onStartSuccess(AdvertiseSettings st) {
                Log.i(TAG, "BLE wake advertising started, mode=" + st.getMode() + " tx=" + st.getTxPowerLevel());
            }
            @Override public void onStartFailure(int e) {
                Log.w(TAG, "BLE wake advertising failed code=" + e);
            }
        };
        adv.startAdvertising(s, d, cb);
    }

    @Override protected void onDestroy() {
        if (adv != null && cb != null) {
            try { adv.stopAdvertising(cb); } catch (Throwable ignored) {}
        }
        super.onDestroy();
    }
}
