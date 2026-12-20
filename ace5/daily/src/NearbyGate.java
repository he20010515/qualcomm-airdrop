package home.ace.drop;

import java.util.HashMap;

// A short-lived, in-memory suppression key, never an identity or a trust decision.
final class NearbyGate {
    private final HashMap<Integer,Long> recent=new HashMap<>();
    private long next,window=-1;
    private int uses;
    boolean take(long now,int rssi,long ageMs,byte[] record,int source,boolean occupied){
        if(record==null||record.length<20||record[0]!=5||record[1]!=18||
                rssi < -68||rssi>=0||ageMs<0||ageMs>5000)return false;
        recent.values().removeIf(t->now-t>=20000);
        if(recent.containsKey(source)){recent.put(source,now);return false;}
        if(recent.size()>=64||occupied||now<next)return false;
        if(window<0||now-window>=3600000L){window=now;uses=0;}
        if(uses>=6)return false;
        recent.put(source,now);
        uses++;
        next=now+8000;
        return true;
    }
    void pause(long now,boolean closedByUser){
        next=Math.max(next,now+(closedByUser?90000:3500));
    }
}
