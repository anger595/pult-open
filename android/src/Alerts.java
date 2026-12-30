package ru.pult.personal;

import android.app.*;
import android.app.job.*;
import android.content.*;
import android.os.Build;
import android.content.pm.PackageManager;
import org.json.*;
import java.util.Calendar;
import static ru.pult.personal.Api.obj;

public final class Alerts extends JobService {
    static final int JOB=201;
    static void schedule(Context context){
        JobScheduler scheduler=context.getSystemService(JobScheduler.class);
        if(scheduler.getPendingJob(JOB)==null)
            scheduler.schedule(new JobInfo.Builder(JOB,new ComponentName(context,Alerts.class))
                .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY).setPeriodic(900000L).setPersisted(true).build());
    }
    static boolean allowed(Context c){
        return c.getSystemService(NotificationManager.class).areNotificationsEnabled() &&
            (Build.VERSION.SDK_INT<33 || c.checkSelfPermission("android.permission.POST_NOTIFICATIONS")==PackageManager.PERMISSION_GRANTED);
    }
    static synchronized void deliver(Context ctx,Api api,JSONArray events,JSONObject settings){
        if(!api.paired()||!allowed(ctx)||events==null||settings==null)return;
        long last=api.prefs.getLong("last",0);
        int start=settings.optInt("quietFrom"),end=settings.optInt("quietTo"),hour=Calendar.getInstance().get(Calendar.HOUR_OF_DAY);
        boolean quiet=settings.optBoolean("quiet")&&(start<=end?hour>=start&&hour<end:hour>=start||hour<end);
        NotificationManager mgr=ctx.getSystemService(NotificationManager.class);
        int count=0,max=-1;String text="";
        long latest=last;
        for(int i=0;i<events.length();i++){
            JSONObject row=events.optJSONObject(i);if(row==null)continue;
            long id=row.optLong("id");int level=row.optInt("level");
            latest=Math.max(latest,id);
            if(id<=last || level<settings.optInt("level",1)||row.optLong("ts")<System.currentTimeMillis()/1000-86400)continue;
            if(level>=max){text=row.optString("message");max=level;}
            count++;
        }
        if(count>0 && quiet)return;
        if(count>0){
            String key=max==2?"important":"normal";
            mgr.createNotificationChannel(new NotificationChannel(key,max==2?"Важные события":"События",
                    max==2?NotificationManager.IMPORTANCE_HIGH:NotificationManager.IMPORTANCE_DEFAULT));
            Intent intent=new Intent(ctx,Main.class).putExtra("journal",true);
            PendingIntent tap=PendingIntent.getActivity(ctx,1,intent,PendingIntent.FLAG_IMMUTABLE|PendingIntent.FLAG_UPDATE_CURRENT);
            Notification n=new Notification.Builder(ctx,key).setSmallIcon(R.drawable.notice)
                    .setContentTitle(count==1?"Пульт":"Пульт · событий "+count)
                    .setContentText(text).setCategory(Notification.CATEGORY_STATUS)
                    .setContentIntent(tap).setVisibility(Notification.VISIBILITY_SECRET).setAutoCancel(true).build();
            mgr.notify(210+max,n);
        }
        api.prefs.edit().putLong("last",latest).apply();
    }
    private volatile boolean stopped;
    @Override public boolean onStartJob(JobParameters params) {
        stopped=false;
        new Thread(()->{
            Api api=new Api(this);
            try {
                if(api.paired()&&allowed(this)){
                    JSONObject data=api.call("alerts",obj("after",api.prefs.getLong("last",0)));
                    if(!stopped)deliver(this,api,data.getJSONArray("events"),data.getJSONObject("settings"));
                }
            }catch(Exception ignored){}
            if(!stopped) getMainExecutor().execute(()->jobFinished(params,false));
        }).start();
        return true;
    }
    @Override public boolean onStopJob(JobParameters params){stopped=true;return true;}
}
