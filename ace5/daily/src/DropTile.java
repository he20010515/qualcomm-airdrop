package home.ace.drop;
import android.app.PendingIntent;
import android.content.Intent;
import android.service.quicksettings.*;
import android.os.*;
public final class DropTile extends TileService {
    final Handler h=new Handler(Looper.getMainLooper());
    final Runnable update=new Runnable(){public void run(){render();h.postDelayed(this,1000);}};
    @Override public void onStartListening(){h.removeCallbacks(update);update.run();}
    @Override public void onStopListening(){h.removeCallbacks(update);}
    void render(){
        Tile t=getQsTile(); if(t==null)return;
        t.setState(Transfer.active?Tile.STATE_ACTIVE:Tile.STATE_INACTIVE);
        t.setLabel("隔空投送");
        t.setSubtitle(Transfer.active?Transfer.summary():"所有人 · 10 分钟");
        t.updateTile();
    }
    @Override public void onClick(){
        Runnable click=()->startActivityAndCollapse(PendingIntent.getActivity(this,0,
                new Intent(this,Toggle.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                PendingIntent.FLAG_IMMUTABLE|PendingIntent.FLAG_UPDATE_CURRENT));
        if(isLocked())unlockAndRun(click);else click.run();
    }
}
