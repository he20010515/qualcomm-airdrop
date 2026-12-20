package home.ace.drop;
import android.content.*;
import android.service.quicksettings.TileService;
public final class Boot extends BroadcastReceiver {
    public void onReceive(Context c,Intent i){
        Transfer.channels(c);
        TileService.requestListeningState(c,new ComponentName(c,DropTile.class));
    }
}
