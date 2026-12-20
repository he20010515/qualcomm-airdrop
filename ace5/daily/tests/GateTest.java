package home.ace.drop;
public class GateTest {
    public static void main(String[] args){
        NearbyGate gate=new NearbyGate();
        byte[] data=new byte[20];data[0]=5;data[1]=18;
        assert !gate.take(10,-80,0,data,1,false);
        assert !gate.take(10,127,0,data,1,false);
        assert !gate.take(10,-60,5001,data,1,false);
        assert !gate.take(10,-60,0,new byte[]{5,18},1,false);
        assert !gate.take(10,-60,0,new byte[20],1,false);
        assert gate.take(10,-60,0,data,1,false);
        for(int i=1;i<=6;i++)assert !gate.take(i*10000,-60,0,data,1,i<5);
        assert !gate.take(60001,-60,0,data,2,true);
        assert gate.take(60002,-60,0,data,2,false);
        assert !gate.take(61000,-60,0,data,3,false);
        gate.pause(62000,true);
        assert !gate.take(90000,-60,0,data,3,false);
        for(int i=1;i<=4;i++)assert gate.take(152000+i*30000,-60,0,data,3,false);
        assert !gate.take(900000,-60,0,data,3,false);
        assert gate.take(3600010,-60,0,data,3,false);
        gate.pause(3645010,false);
        assert !gate.take(3647000,-60,0,data,1,false);
        assert gate.take(3650000,-60,0,data,1,false);
        System.out.println("NearbyGate OK");
    }
}
