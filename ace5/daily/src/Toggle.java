package home.ace.drop;
import android.app.Activity;
import android.os.Bundle;
public final class Toggle extends Activity {
    protected void onCreate(Bundle b){
        super.onCreate(b);
        Transfer.command(this,Transfer.active?"hide":"receive");
        finish();
    }
}
