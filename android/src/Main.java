package ru.pult.personal;

import android.app.*;
import android.content.*;
import android.content.pm.*;
import android.graphics.*;
import android.graphics.drawable.*;
import android.hardware.biometrics.*;
import android.os.*;
import android.view.*;
import android.widget.*;
import java.util.concurrent.*;
import org.json.*;
import static ru.pult.personal.Api.obj;

public final class Main extends Pages {
    private final ExecutorService worker=Executors.newSingleThreadExecutor();
    private final Handler ui=new Handler(Looper.getMainLooper());
    private boolean foreground,prompting,loading,sending;
    private int generation;
    private CancellationSignal auth;
    private final Runnable periodic=()->refresh(false);
    private final Runnable timeout=()->lock();
    private final BroadcastReceiver receiver=new BroadcastReceiver(){
        @Override public void onReceive(Context c,Intent intent){lock();}
    };

    @Override public void onCreate(Bundle saved) {
        api=new Api(this);palette(api.prefs.getInt("theme",0));
        super.onCreate(saved);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        getWindow().setDecorFitsSystemWindows(false);
        getWindow().setStatusBarColor(Color.TRANSPARENT);getWindow().setNavigationBarColor(Color.TRANSPARENT);
        root=col();setContentView(root);
        root.setOnApplyWindowInsetsListener((v,insets)->{
            Insets a=insets.getInsets(WindowInsets.Type.systemBars()|WindowInsets.Type.displayCutout()|WindowInsets.Type.ime());
            v.setPadding(a.left,a.top,a.right,a.bottom);return insets;
        });
        root.requestApplyInsets();
        if(Build.VERSION.SDK_INT>=33)registerReceiver(receiver,new IntentFilter(Intent.ACTION_SCREEN_OFF),Context.RECEIVER_NOT_EXPORTED);
        else registerReceiver(receiver,new IntentFilter(Intent.ACTION_SCREEN_OFF));
        if(getIntent().getBooleanExtra("journal",false)){page=4;journal=0;}
        lock();
    }
    @Override protected void onNewIntent(Intent intent){
        super.onNewIntent(intent);
        if(intent.getBooleanExtra("journal",false)){page=4;journal=0;if(open)render(false);}
    }
    @Override public void onResume(){
        super.onResume();foreground=true;
        if(!open&&!prompting && api.paired() && !getSystemService(KeyguardManager.class).isKeyguardLocked())authenticate();
        else if(open && api.paired())refresh(false);
    }
    @Override public void onPause(){foreground=false;super.onPause();}
    @Override public void onStop(){if(open)lock();super.onStop();}
    @Override public void onDestroy(){
        unregisterReceiver(receiver);ui.removeCallbacksAndMessages(null);worker.shutdownNow();
        if(auth!=null)auth.cancel();super.onDestroy();
    }
    @Override public void onBackPressed(){
        if(open&&api.paired()&&page!=0)go(0);
        else {lock();moveTaskToBack(true);}
    }

    void base(){
        root.removeAllViews();root.setBackgroundColor(bg);
        int flags=WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS|WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS;
        getWindow().getInsetsController().setSystemBarsAppearance(dark?0:flags,flags);
        if(Build.VERSION.SDK_INT>=29)getWindow().setNavigationBarContrastEnforced(false);
    }
    void lock(){
        generation++;open=false;online=false;prompting=false;loading=false;sending=false;snapshot=null;
        if(auth!=null){auth.cancel();auth=null;}
        if(dialog!=null)dialog.dismiss();dialog=null;graph=null;scroll=null;body=null;
        ui.removeCallbacks(periodic);ui.removeCallbacks(timeout);base();
        LinearLayout l=col();l.setGravity(Gravity.CENTER_HORIZONTAL);pad(l,24,30);
        root.addView(new Space(this),new LinearLayout.LayoutParams(MATCH,0,1));add(root,l);
        ImageView logo=new ImageView(this);logo.setImageResource(R.drawable.icon);l.addView(logo,dp(82),dp(82));
        gap(l,20);fit(l,text("Пульт",35,ink,true));gap(l,8);
        fit(l,text(api.paired()?"Доступ защищён":"Личный центр управления",16,muted,false));gap(l,37);
        add(l,button(api.paired()?"Разблокировать":"Подключить телефон",8,true,this::authenticate));
        if(api.paired()){
            gap(l,12);add(l,button("Сбросить подключение",-1,false,()->confirm("Удалить ключи телефона?",
                "Для входа понадобится новый код. Отзовите прежний доступ на VPS.",()->{api.forget();lock();})));
        }
        root.addView(new Space(this),new LinearLayout.LayoutParams(MATCH,0,1));
        TextView foot=hint("Версия 0.1.1");foot.setGravity(Gravity.CENTER);add(root,foot);gap(root,22);
    }

    void authenticate(){
        if(prompting||isFinishing())return;
        if(!getSystemService(KeyguardManager.class).isDeviceSecure()){
            toast("Сначала установите PIN-код или пароль блокировки Android");return;
        }
        auth=new CancellationSignal();prompting=true;int session=generation;
        new BiometricPrompt.Builder(this).setTitle("Открыть Пульт")
                .setSubtitle("Подтвердите доступ к устройствам")
                .setAllowedAuthenticators(BiometricManager.Authenticators.BIOMETRIC_STRONG
                       |BiometricManager.Authenticators.DEVICE_CREDENTIAL).build()
                .authenticate(auth,getMainExecutor(),new BiometricPrompt.AuthenticationCallback(){
                    @Override public void onAuthenticationError(int code,CharSequence msg){
                        if(session==generation){prompting=false;auth=null;}
                    }
                    @Override public void onAuthenticationSucceeded(BiometricPrompt.AuthenticationResult result){
                        if(session!=generation||isDestroyed())return;
                        prompting=false;auth=null;
                        if(getSystemService(KeyguardManager.class).isKeyguardLocked()){lock();return;}
                        open=true;ui.postDelayed(timeout,265000);
                        if(api.paired())enter();else pairScreen();
                    }
                });
    }

    void pairScreen(){
        base();
        ScrollView s=new ScrollView(this);LinearLayout l=col();pad(l,19,24);s.addView(l);add(root,s);
        fit(l,icon(8,blue,pale,27,13));gap(l,20);add(l,text("Подключение",28,ink,true));gap(l,9);
        add(l,text("Введите адрес вашего VPS и одноразовый код с ноутбука.",15,muted,false));gap(l,22);
        LinearLayout panel=surface(l);add(panel,label("Адрес сервера"));gap(panel,8);
        EditText u=field("https://сервер:6443","");u.setInputType(17);add(panel,u);gap(panel,17);
        add(panel,label("Код сопряжения"));gap(panel,8);EditText pass=field("16 знаков","");pass.setInputType(129);
        pass.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);add(panel,pass);gap(panel,18);
        TextView result=hint("Код действует 10 минут.");add(panel,result);gap(panel,16);
        add(panel,button("Подключить",12,true,()->{
            if(sending)return;sending=true;
            String address=u.getText().toString(),value=pass.getText().toString();
            result.setText("Проверяем защищённое соединение…");int session=generation;
            worker.execute(()->{
                try {
                    api.pair(address,value);
                    ui.post(()->{if(session!=generation)return;sending=false;pass.setText("");enter();});
                }catch(Exception e){ui.post(()->{if(session!=generation)return;sending=false;result.setTextColor(red);result.setText(error(e));});}
            });
        }));
        add(l,hint("Для нового кода выполните на VPS"));gap(l,6);
        TextView cmd=text("~/.local/bin/pult pair phone",14,blue,true);cmd.setTypeface(Typeface.MONOSPACE);add(l,cmd);
        gap(l,16);add(l,button("Назад",10,false,this::lock));
    }
    void enter(){
        Alerts.schedule(this);
        Updates.check(this,false);
        if(Build.VERSION.SDK_INT>=33&&!api.prefs.getBoolean("asked",false)){
            api.prefs.edit().putBoolean("asked",true).apply();
            requestPermissions(new String[]{"android.permission.POST_NOTIFICATIONS"},51);
        }
        try{snapshot=api.cached();}catch(Exception ignored){}
        status="Подключаемся…";render(false);refresh(false);
    }
    void refresh(boolean forced){
        if(!open||!api.paired()||loading||isDestroyed())return;
        loading=true;ui.removeCallbacks(periodic);
        final int session=generation,tab=page,range=hours;
        if(forced&&statusText!=null)statusText.setText("Обновление…");
        worker.execute(()->{
            try{
                JSONObject data=api.call("sync",obj());
                api.save(data);
                if(session!=generation)return;
                Alerts.deliver(this,api,array(data,"notifications"),data.optJSONObject("settings"));
                JSONObject points=null;
                if(tab==1||tab==2){
                    try{points=api.call("history",obj("src",tab==1?"pc":"vps","hours",range));}catch(Exception ignored){}
                }
                final JSONObject series=points;
                ui.post(()->{
                    if(session!=generation)return;
                    snapshot=data;online=true;loading=false;
                    if(tab==page&&range==hours)graph=series;
                    status="Обновлено в "+time(data.optLong("ts"),"HH:mm:ss");
                    render(true);
                    boolean busy=false;
                    for(int i=0;i<array(data,"commands").length();i++){
                        String state=array(data,"commands").optJSONObject(i).optString("state");
                        if(state.equals("sent")||state.equals("waiting"))busy=true;
                    }
                    ui.postDelayed(periodic,tab!=page||range!=hours?150:busy?4000:30000);
                });
            }catch(Exception e){
                ui.post(()->{
                    if(session!=generation)return;online=false;loading=false;status=error(e);
                    if("unauthorized".equals(e.getMessage())||"forbidden".equals(e.getMessage())){
                        api.forget();lock();toast(status);return;
                    }
                    if(e instanceof java.security.GeneralSecurityException){lock();toast(status);return;}
                    render(true);ui.postDelayed(periodic,15000);
                });
            }
        });
    }
    void send(String route,JSONObject data,String message){
        if(!open || !online){toast("Дождитесь связи с Пультом");return;}
        if(sending){toast("Запрос уже отправлен");return;}
        int session=generation;sending=true;
        worker.execute(()->{
            try{
                JSONObject answer=api.call(route,data);
                ui.post(()->{
                    if(session!=generation)return;sending=false;
                    if("confirm".equals(answer.optString("state"))){
                        String action=data.optString("action");
                        String title=action.equals("reboot")?"Перезагрузить ноутбук?":"Выключить ноутбук?";
                        askPower(title,accept->send("confirm",obj("id",answer.optString("id"),"action",action,"accept",accept),
                            accept?"Подтверждено":"Отменено"));
                    }else if(!message.isEmpty())toast(message);
                    refresh(false);ui.postDelayed(()->{if(session==generation)refresh(false);},2600);
                });
            }catch(Exception e){ui.post(()->{
                if(session!=generation)return;sending=false;toast(error(e));refresh(false);
            });}
        });
    }
    @Override void go(int index){
        page=index;graph=null;render(false);if(index==1||index==2)refresh(false);
    }

    @Override void render(boolean keep){
        if(!open||!api.paired())return;
        int offset=keep&&scroll!=null?scroll.getScrollY():0;
        base();
        LinearLayout header=row();pad(header,19,compact()?9:13);add(root,header);
        if(page==5){
            View back=icon(10,ink,card,20,10);touch(back,()->go(0));fit(header,back);gap(header,11);
        }
        LinearLayout name=col();grow(header,name);
        String[] titles={"Пульт","Ноутбук","Сервер","Проекты","Журнал","Настройки"};
        fit(name,text(titles[page],page==0?29:25,ink,true));gap(name,3);
        statusText=text(status,12,online?muted:orange,false);fit(name,statusText);
        LinearLayout refresh=icon(5,ink,card,20,11);
        touch(refresh,()->refresh(true));refresh.setContentDescription("Обновить");fit(header,refresh);
        gap(header,9);LinearLayout pref=icon(page==5?8:6,ink,card,20,11);
        pref.setContentDescription(page==5?"Заблокировать":"Настройки");
        touch(pref,()->{if(page==5)lock();else go(5);});fit(header,pref);
        scroll=new ScrollView(this);scroll.setVerticalScrollBarEnabled(false);
        body=col();pad(body,16,5);scroll.addView(body);root.addView(scroll,new LinearLayout.LayoutParams(MATCH,0,1));
        if(!online){
            TextView t=text(snapshot==null?"Здесь появятся данные после подключения":"Сохранённая копия от "+when(snapshot.optLong("ts"))+" · команды отключены",14,orange,true);
            t.setBackground(rounded(warm,17));pad(t,14,13);add(body,t);gap(body,11);
        }
        if(snapshot!=null){
            switch(page){
                case 0:home();break;
                case 1:case 2:machine(page==1);break;
                case 3:projects();break;
                case 4:events();break;
                case 5:settings();break;
            }
        }
        if(page==5&&snapshot==null)add(body,button("Сбросить подключение",-1,false,()->confirm("Удалить ключи?",
                "Для подключения потребуется новый код.",()->{api.forget();lock();})));
        gap(body,20);
        LinearLayout bar=row();bar.setBackgroundColor(card);pad(bar,5,7);add(root,bar);
        String[] nav={"Обзор","Ноутбук","Сервер","Проекты","Журнал"};
        for(int i=0;i<5;i++){
            int n=i;LinearLayout item=col();item.setGravity(Gravity.CENTER);pad(item,0,6);
            int color=page==i?blue:muted;
            LinearLayout chip=icon(i,color,0,21,0);chip.setGravity(Gravity.CENTER);
            chip.setBackground(rounded(page==i?pale:0,17));item.addView(chip,dp(52),dp(30));
            gap(item,3);fit(item,text(nav[i],11,color,page==i));
            touch(item,()->go(n));grow(bar,item);
        }
        ScrollView here=scroll;
        if(offset>0)here.post(()->here.scrollTo(0,offset));
    }
}
