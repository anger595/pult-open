package ru.pult.personal;

import android.app.*;
import android.content.*;
import android.graphics.*;
import android.graphics.drawable.*;
import android.os.*;
import android.view.*;
import android.widget.*;
import java.util.*;
import org.json.*;
import static ru.pult.personal.Api.obj;

abstract class Pages extends Kit {
    LinearLayout root,body;
    ScrollView scroll;
    TextView statusText;
    Api api;
    JSONObject snapshot,graph;
    boolean open,online;
    int page,hours=1,journal;
    String status="";
    Dialog dialog;
    abstract void go(int index);
    abstract void render(boolean keep);
    abstract void refresh(boolean forced);
    abstract void send(String route,JSONObject data,String message);
    abstract void lock();

    void confirm(String title,String message,Runnable yes){
        dialog=new AlertDialog.Builder(this).setTitle(title).setMessage(message).setNegativeButton("Отмена",null)
           .setPositiveButton("Продолжить",(d,w)->yes.run()).show();
    }
    void askPower(String title,java.util.function.Consumer<Boolean> f){
        AlertDialog d=new AlertDialog.Builder(this).setTitle(title)
          .setMessage("Это отдельное подтверждение. Сохраните работу на ноутбуке. Подтверждение действует 45 секунд.")
          .setNegativeButton("Отмена",(v,w)->f.accept(false)).setPositiveButton("Подтверждаю",(v,w)->f.accept(true)).create();
        d.setCanceledOnTouchOutside(false);d.setOnCancelListener(v->f.accept(false));d.show();
        d.getButton(-1).setTextColor(red);d.getButton(-1).setEnabled(false);
        d.getButton(-1).postDelayed(()->d.getButton(-1).setEnabled(true),1500);dialog=d;
    }
    void act(String action,String arg,String title){
        confirm(title,"Команда будет отправлена один раз. Срок действия — 45 секунд.",
            ()->send("action",obj("action",action,"arg",arg),"Команда ожидает выполнения"));
    }
    void chooseSleep(){
        String[] times={"0","5","15","30","60","120"};
        dialog=new AlertDialog.Builder(this).setTitle("Сон при работе от сети")
             .setItems(new String[]{"Никогда","Через 5 минут","Через 15 минут","Через 30 минут","Через 1 час","Через 2 часа"},
                 (d,w)->act("sleep",times[w],w==0?"Отключить сон от сети?":"Сон через "+times[w]+" мин?"))
             .setNegativeButton("Отмена",null).show();
    }
    void actionPair(LinearLayout p,View a,View b){
        LinearLayout l=row();grow(l,a);gap(l,9);grow(l,b);add(p,l);
    }
    void accentButton(LinearLayout l,String text,Runnable action){
        TextView t=text(text,14,blue,true);pad(t,4,5);touch(t,action);fit(l,t);
    }
    boolean observing(){JSONObject pc=snapshot.optJSONObject("pc");return pc!=null&&pc.optBoolean("observer");}
    boolean livePC(){return online&&!observing()&&"online".equals(snapshot.optString("pcState"));}
    boolean liveVps(){
        JSONObject v=snapshot.optJSONObject("vps");
        return online&&v!=null&&now()-v.optLong("ts")<=80;
    }
    TextView pcState(){
        if(!online)return badge("Сохранено",0);
        switch(snapshot.optString("pcState")){
            case "online":return observing()?badge("Наблюдение",3):badge("●  Онлайн",1);
            case "offline":return badge("Нет связи",2);
            case "stale":return badge("Нет свежих данных",3);
            default:return badge("Нет данных",0);
        }
    }
    TextView projectStatus(JSONObject p){
        if(!online)return badge("Копия",0);
        return p.isNull("ok")?badge("Нет данных",0):p.optBoolean("ok")?badge("Работает",1):badge("Сбой",2);
    }
    void stat(LinearLayout row,String label,String val,int amount,int color,boolean light){
        LinearLayout l=col();grow(row,l);fit(l,text(label,12,light?0xffdce7ff:muted,false));gap(l,5);
        fit(l,text(val,23,light?WHITE:ink,true));gap(l,9);
        LinearLayout bar=row();bar.setBackground(rounded(light?0x40ffffff:track,5));l.addView(bar,MATCH,dp(5));
        if(amount>0){
            View value=new View(this);value.setBackground(rounded(color,5));
            bar.setWeightSum(100);bar.addView(value,new LinearLayout.LayoutParams(0,MATCH,Math.min(100,amount)));
        }
    }
    void stats(LinearLayout p,JSONObject m,boolean pc){
        LinearLayout l=row();add(p,l);
        stat(l,"CPU",pct(m,"cpu"),m.optInt("cpu"),pc?WHITE:blue,pc);gap(l,17);
        stat(l,"Память",pct(m,"ram"),m.optInt("ram"),pc?WHITE:0xff28b399,pc);gap(l,17);
        String k=pc?"battery":"disk";
        stat(l,pc?"Заряд":"Диск",pct(m,k),m.optInt(k),pc?0xff7ef3c9:0xff8880e8,pc);
    }
    void pcCard(boolean main){
        JSONObject pc=snapshot.optJSONObject("pc");
        LinearLayout card=surface(body);
        GradientDrawable gradient=new GradientDrawable(GradientDrawable.Orientation.TL_BR,
                new int[]{0xff174bbb,0xff2863ec,0xff3554d3});
        gradient.setCornerRadius(dp(22));card.setBackground(gradient);
        LinearLayout top=row();add(card,top);fit(top,icon(1,WHITE,0x29ffffff,23,9));gap(top,11);
        grow(top,text("Ноутбук",18,WHITE,true));fit(top,pcState());
        if(pc!=null){
            gap(card,14);stats(card,pc,true);gap(card,10);
            LinearLayout bottom=row();add(card,bottom);
            String connected=pc.isNull("ac")?"":pc.optBoolean("ac")?"От сети":"От батареи";
            grow(bottom,text(livePC()?connected+"   ·   "+time(pc.optLong("ts"),"HH:mm:ss"):"Связь "+when(pc.optLong("ts")),13,0xffdfebff,false));
            if(main)fit(bottom,glyph(7,WHITE,17));
        }else {gap(card,12);add(card,text("Агент ещё не выходил на связь",14,WHITE,false));}
        if(main)touch(card,()->go(1));
    }
    void vpsCard(boolean main){
        JSONObject v=snapshot.optJSONObject("vps");
        LinearLayout l=surface(body);LinearLayout top=row();add(l,top);fit(top,icon(2,blue,pale,22,9));gap(top,11);
        LinearLayout name=col();grow(top,name);fit(name,text("VPS",18,ink,true));gap(name,2);
        if(v!=null)fit(name,hint(liveVps()?"Нагрузка "+array(v,"load").optString(0)+" · "+time(v.optLong("ts"),"HH:mm:ss"):when(v.optLong("ts"))));
        fit(top,liveVps()?badge("●  Онлайн",1):badge(online?"Нет данных":"Копия",0));
        if(v!=null){gap(l,12);stats(l,v,false);}
        if(main)touch(l,()->go(2));
    }
    boolean compact(){return page==0&&getResources().getConfiguration().screenHeightDp<830;}
    @Override LinearLayout surface(LinearLayout p){
        LinearLayout l=super.surface(p);
        if(compact())pad(l,17,12);
        return l;
    }
    void home(){
        pcCard(true);vpsCard(true);
        if(livePC()){
            actionPair(body,button("Блокировка",8,false,()->act("lock","","Заблокировать ноутбук?")),
                    button("Автосон",15,false,this::chooseSleep));gap(body,compact()?3:11);
        }
        JSONArray cmds=array(snapshot,"commands"),events=array(snapshot,"events");
        int active=0;
        for(int i=0;i<cmds.length();i++)if(pending(cmds.optJSONObject(i)))active++;
        if(active>0){
            heading(body,"Активные задачи · "+active);LinearLayout c=surface(body);
            for(int i=0;i<cmds.length();i++){JSONObject x=cmds.optJSONObject(i);if(pending(x))command(c,x);}
        }
        LinearLayout head=heading(body,"Проекты");accentButton(head,"Все",()->go(3));
        LinearLayout list=surface(body);
        JSONArray items=array(snapshot,"projects");
        if(items.length()==0)add(list,hint("Подключите проект для мониторинга"));
        for(int i=0;i<Math.min(items.length(),4);i++){
            if(i>0){
                if(compact()){gap(list,8);View divider=new View(this);divider.setBackgroundColor(border);list.addView(divider,MATCH,dp(1));gap(list,8);}
                else line(list);
            }
            projectHeader(list,items.optJSONObject(i),true);
        }
        touch(list,()->go(3));
        LinearLayout last=heading(body,"События");accentButton(last,"Журнал",()->go(4));
        LinearLayout notes=surface(body);
        for(int i=0;i<Math.min(4,events.length());i++){
            if(i>0)line(notes);event(notes,events.optJSONObject(i));
        }
        if(events.length()==0)add(notes,hint("Пока нет событий"));
    }
    void machine(boolean pc){
        JSONObject m=snapshot.optJSONObject(pc?"pc":"vps");
        if(pc)pcCard(false);else vpsCard(false);
        if(m==null)return;
        if(pc&&observing()&&online){
            LinearLayout a=surface(body);
            add(a,hint("Служба загрузки передаёт только метрики. Команды доступны после входа в Windows."));
        }else if(pc&&!livePC()){
            LinearLayout old=surface(body);
            add(old,text("Последняя связь "+when(m.optLong("ts")),15,orange,true));gap(old,7);
            add(old,hint("Состояние питания неизвестно. Ниже сохранённые значения."));
        }
        LinearLayout panel=surface(body);
        add(panel,label("История нагрузки"));gap(panel,13);
        segments(panel,new String[]{"Час","Сутки","Неделя"},hours==1?0:hours==24?1:2,i->{
            hours=new int[]{1,24,168}[i];graph=null;render(true);refresh(false);
        });gap(panel,16);
        JSONArray points=array(graph,"points");
        if(points.length()==0){add(panel,hint(online?"Загружаем измерения…":"Нет сохранённого графика"));}
        else {
            panel.addView(new Plot(points,graph.optInt("step"),graph.optLong("ts"),hours),MATCH,dp(148));
            gap(panel,9);LinearLayout legend=row();add(panel,legend);
            fit(legend,text("●  CPU",12,blue,true));gap(legend,18);
            fit(legend,text("●  Память",12,green,true));gap(legend,18);
            fit(legend,text("●  Диск",12,c(0x865bd5,0xc0a1ff),true));
            gap(panel,8);add(panel,hint("Средние за "+(graph.optInt("step")/60)+" мин. Пробелы означают отсутствие данных."));
        }
        LinearLayout details=surface(body);
        add(details,label("Ресурсы"));
        kv(details,"Память свободна",mb(m.optLong("ramFree"))+" из "+mb(m.optLong("ramTotal")));
        if(!pc)kv(details,"Swap свободно",mb(m.optLong("swapFree"))+" из "+mb(m.optLong("swapTotal")));
        if(pc){
            JSONArray disks=array(m,"disks");
            for(int i=0;i<disks.length();i++){
                JSONObject d=disks.optJSONObject(i);kv(details,"Свободно "+d.optString("name"),mb(d.optLong("free"))+" из "+mb(d.optLong("total")));
            }
            kv(details,"CPU / GPU",temp(m,"cpuTemp")+" / "+temp(m,"gpuTemp"));
        } else {
            kv(details,"Диск свободен",mb(m.optLong("diskFree"))+" из "+mb(m.optLong("diskTotal")));
            JSONArray load=array(m,"load");
            kv(details,"За 1 / 5 / 15 мин",load.optString(0)+"   "+load.optString(1)+"   "+load.optString(2));
        }
        line(details);
        kv(details,"Загрузка",speed(m.optLong("rx")));kv(details,"Отдача",speed(m.optLong("tx")));
        if(!pc){kv(details,"Получено / отдано",mb(m.optLong("rxBytes")/1048576)+" / "+mb(m.optLong("txBytes")/1048576));}
        kv(details,"Время работы",duration(m.optLong("uptime")));
        if(pc)windows(m);else server();
    }
    void windows(JSONObject m){
        LinearLayout l=surface(body);add(l,label("Питание и агент"));
        kv(l,"Агент",str(m,"version")+" · "+(livePC()?"в сети":observing()?"служба загрузки":"нет связи"));
        kv(l,"Питание",m.isNull("ac")?"—":m.optBoolean("ac")?"от сети":"батарея");
        kv(l,"Сон от сети",sleep(m,"sleepAC"));kv(l,"От батареи",sleep(m,"sleepDC"));
        if(livePC()){
            gap(l,16);add(l,button("Настроить сон от сети",15,false,this::chooseSleep));
            heading(body,"Управление");
            LinearLayout controls=surface(body);
            add(controls,button("Заблокировать ноутбук",8,true,()->act("lock","","Заблокировать ноутбук?")));
            JSONArray apps=array(m,"apps");
            for(int i=0;i<apps.length();i++){
                String arg=apps.optString(i),app=arg.equals("paint")?"Paint":"Блокнот";
                line(controls);add(controls,label(app));gap(controls,10);
                actionPair(controls,button("Открыть",-1,false,()->act("start",arg,"Открыть "+app+"?")),
                        button("Закрыть",-1,false,()->act("stop",arg,"Закрыть "+app+"?")));
            }
            gap(controls,9);add(controls,hint("Закрыть можно только окно, запущенное агентом. Изменения не будут отброшены принудительно."));
            line(controls);
            for(String a:new String[]{"reboot","shutdown"}){
                TextView b=text(a.equals("reboot")?"Перезагрузить…":"Выключить…",15,red,true);
                b.setGravity(Gravity.CENTER);pad(b,8,13);b.setBackground(rounded(bad,13));
                touch(b,()->send("action",obj("action",a),""));add(controls,b);gap(controls,6);
            }
        }
        if(observing())return;
        heading(body,"Активные процессы");LinearLayout processes=surface(body);
        JSONArray items=array(m,"processes");
        for(int i=0;i<items.length();i++){
            JSONObject row=items.optJSONObject(i);
            kv(processes,row.optString("name"),fmt(row.optDouble("cpu"))+"%  ·  "+mb(row.optLong("mb")));
        }
    }
    void server(){
        LinearLayout l=surface(body);add(l,label("Пульт · "+str(snapshot,"version")));
        JSONObject tls=snapshot.optJSONObject("tls");
        if(tls!=null){
            kv(l,"Проверка HTTPS",tls.optBoolean("ok")?"Успешно":"Ошибка");
            kv(l,"Сертификат до",when(tls.optLong("cert")));
        }
        heading(body,"Службы systemd");
        JSONArray items=array(snapshot,"services");
        for(int i=0;i<items.length();i++){
            JSONObject s=items.optJSONObject(i);l=surface(body);String name=s.optString("name");
            String state=s.optString("state");
            LinearLayout head=row();add(l,head);grow(head,label(name));
            fit(head,state.equals("active")?badge("Активна",1):badge(state.equals("unknown")?"Нет данных":"Сбой",2));
            gap(l,7);add(l,hint((s.optBoolean("user")?"Пользовательская":"Системная")+" · автоперезапусков "+s.optInt("restarts")));
            if(!state.equals("active"))kv(l,"Результат",str(s,"result"));
            if(s.optBoolean("control")&&liveVps()){
                gap(l,13);add(l,button("Перезапустить",5,false,()->act("restart",name,"Перезапустить "+name+"?")));
            }
        }
    }
    void projectHeader(LinearLayout p,JSONObject project,boolean compact){
        LinearLayout r=row();add(p,r);
        String title=project.optString("name"),id=project.optString("id");
        boolean vi=id.equals("vi"),vz=id.equals("vzhuh");
        TextView badge=text(vi?"VI":vz?"В":title.substring(0,1).toUpperCase(),16,vi?blue:vz?green:muted,true);
        badge.setGravity(Gravity.CENTER);badge.setBackground(rounded(vi?pale:vz?good:bg,13));
        r.addView(badge,dp(41),dp(41));gap(r,11);
        LinearLayout n=col();grow(r,n);fit(n,text(title,16,ink,true));gap(n,4);
        String sub=project.has("installed")?"Сервер "+project.optString("installed"):vi?"Служба бота":project.optString("repo","Проект");
        if(compact&&project.optBoolean("update"))sub+="  ·  "+project.optString("tag");
        fit(n,text(sub,12,muted,false));
        fit(r,projectStatus(project));
    }
    String build(String b){
        switch(b){
            case "success":return "Успешно";case "failure":return "Ошибка";
            case "cancelled":return "Отменено";case "queued":case "waiting":case "pending":return "В очереди";
            case "in_progress":return "Выполняется";case "none":return "Нет запусков";
            case "timed_out":return "Истекло время";case "skipped":return "Пропущено";
            default:return "Нет данных";
        }
    }
    void projects(){
        if(online){add(body,button("Добавить проект",9,true,this::newProject));gap(body,14);}
        JSONArray list=array(snapshot,"projects");
        for(int i=0;i<list.length();i++){
            JSONObject d=list.optJSONObject(i);LinearLayout l=surface(body);projectHeader(l,d,false);line(l);
            kv(l,"Последний успех",when(d.optLong("lastOk")));kv(l,"Установлено",str(d,"installed"));
            if(d.has("cert"))kv(l,"Сертификат до",when(d.optLong("cert")));
            if(d.optBoolean("update")){gap(l,11);fit(l,badge("Новый релиз "+d.optString("tag"),3));}
            else if(d.has("update"))kv(l,"Обновление","Нет более новой версии");
            line(l);add(l,hint(d.optString("repo").isEmpty()?"GitHub не подключён":d.optString("repo")));
            kv(l,"Релиз GitHub",d.has("tag")?d.optString("tag"):d.optBoolean("noRelease")?"Нет релизов":"Нет данных");
            if(d.has("published")) {
                try{kv(l,"Опубликован",when(java.time.Instant.parse(d.optString("published")).getEpochSecond()));}catch(Exception ignored){}
            }
            kv(l,"GitHub Actions",build(d.optString("build")));
            kv(l,"Проверка GitHub",when(Math.max(d.optLong("buildTs"),d.optLong("releaseTs"))));
            if("phone".equals(d.optString("origin"))&&online){
                gap(l,11);add(l,button("Убрать из Пульта",-1,false,()->confirm("Убрать проект?",
                    "Прекратится только мониторинг.",()->send("remove",obj("id",d.optString("id")),"Проект исключён"))));
            }
        }
        LinearLayout codex=surface(body);add(codex,label("Codex"));gap(codex,8);
        add(codex,hint("Нет подключённого источника статусов задач. Сборки GitHub показаны отдельно."));
    }
    void newProject(){
        LinearLayout l=col();pad(l,20,10);
        EditText name=field("Название",""),repo=field("GitHub · владелец/репозиторий","");
        add(l,name);gap(l,10);add(l,repo);gap(l,12);
        JSONArray urls=array(snapshot,"checks");
        ArrayList<String> values=new ArrayList<>();values.add("Без проверки HTTPS");
        for(int i=0;i<urls.length();i++)values.add(urls.optString(i));
        Spinner spinner=new Spinner(this);spinner.setAdapter(new ArrayAdapter<>(this,android.R.layout.simple_spinner_dropdown_item,values));
        add(l,spinner);gap(l,8);add(l,hint("Для проверки доступности добавьте разрешённый адрес в настройках VPS. Для публичного проекта достаточно репозитория."));
        dialog=new AlertDialog.Builder(this).setTitle("Новый проект").setView(l).setNegativeButton("Отмена",null)
          .setPositiveButton("Добавить",(v,w)->send("project",obj("name",name.getText().toString().trim(),
            "repo",repo.getText().toString().trim(),"url",spinner.getSelectedItemPosition()==0?"":spinner.getSelectedItem().toString()),"Проект добавлен")).show();
    }
    boolean pending(JSONObject x){return Arrays.asList("waiting","sent","confirm").contains(x.optString("state"));}
    void event(LinearLayout p,JSONObject e){
        int level=e.optInt("level");LinearLayout r=row();add(p,r);
        fit(r,icon(level==2?18:level==1?13:11,level==2?red:level==1?blue:muted,level==2?bad:level==1?pale:bg,17,8));gap(r,11);
        LinearLayout l=col();grow(r,l);add(l,text(e.optString("message"),14,ink,true));gap(l,4);fit(l,hint(when(e.optLong("ts"))));
    }
    void command(LinearLayout l,JSONObject x){
        String title,state=x.optString("state"),desc;
        switch(x.optString("action")){
            case "lock":title="Блокировка";break;case "sleep":title="Сон от сети, мин";break;
            case "shutdown":title="Выключение";break;case "reboot":title="Перезагрузка";break;
            case "start":title="Открыть";break;case "stop":title="Закрыть";break;default:title="Перезапуск";
        }
        switch(state){
            case "confirm":desc="Подтверждение";break;case "sent":desc="Передана";break;case "waiting":desc="Ожидает";break;
            case "done":desc="Выполнена";break;case "rejected":desc="Отклонена";break;default:desc="Ошибка";
        }
        LinearLayout r=row();add(l,r);grow(r,label(title+" "+x.optString("arg")));
        fit(r,badge(desc,pending(x)?3:state.equals("done")?1:2));gap(l,7);
        String msg="";
        switch(x.optString("result")){
            case "expired":msg="истёк срок";break;case "unconfirmed":case "uncertain":msg="нет подтверждения результата";break;
            case "user_input":msg="проверьте окно на ноутбуке";break;case "scheduled":msg="запрос принят Windows";break;
            case "cancel":msg="отменено";break;case "revoked":msg="доступ отозван";break;
            case "not_running":msg="нет окна, открытого агентом";break;case "failed":msg="системная ошибка";break;
        }
        add(l,hint(when(x.optLong("created"))+(msg.isEmpty()?"":" · "+msg)));gap(l,8);
    }
    void events(){
        LinearLayout l=surface(body);
        segments(l,new String[]{"Оповещения","Команды","Все"},journal,i->{journal=i;render(false);});
        JSONArray notes=array(snapshot,new String[]{"notifications","commands","events"}[journal]);
        if(notes.length()==0){gap(l,20);add(l,hint("Записей пока нет"));}
        for(int i=0;i<notes.length();i++){
            line(l);if(journal==1)command(l,notes.optJSONObject(i));else event(l,notes.optJSONObject(i));
        }
    }
    void settings(){
        LinearLayout l=surface(body);add(l,label("Оформление"));gap(l,12);
        segments(l,new String[]{"Система","Светлая","Тёмная"},api.prefs.getInt("theme",0),
            i->{api.prefs.edit().putInt("theme",i).apply();palette(i);render(true);});
        l=surface(body);add(l,label("Обновления · "+Updates.VERSION));gap(l,9);
        CheckBox automatic=new CheckBox(this);automatic.setText("Загружать новые версии автоматически");
        automatic.setTextColor(ink);automatic.setChecked(api.prefs.getBoolean("auto",true));
        automatic.setOnCheckedChangeListener((v,on)->api.prefs.edit().putBoolean("auto",on).apply());add(l,automatic);
        add(l,hint("Проверка при входе раз в 6 часов. Установка с подтверждением Android."));gap(l,12);
        String ready=api.prefs.getString("ready",Updates.VERSION);
        if(Updates.newer(ready,Updates.VERSION)&&Updates.apk(this).exists()){
            add(l,button("Установить "+ready,12,true,()->Updates.install(this)));gap(l,8);
        }
        add(l,button("Проверить обновления",5,false,()->Updates.check(this,true)));
        l=surface(body);add(l,label("Уведомления"));gap(l,9);
        add(l,hint("Фоновая проверка запрашивается каждые 15 минут. Android может её отложить."));
        gap(l,12);
        add(l,button(Alerts.allowed(this)?"Настройки Android":"Разрешить уведомления",13,false,()->
            startActivity(new Intent(android.provider.Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(android.provider.Settings.EXTRA_APP_PACKAGE,getPackageName()))));
        JSONObject s=snapshot.optJSONObject("settings");if(s!=null){
            kv(l,"Память / диск",s.optInt("ram")+"% / "+s.optInt("disk")+"%");
            kv(l,"Без агента",s.optInt("offline")+" с");kv(l,"Сбой службы",s.optInt("failure")+" с");
            kv(l,"До конца HTTPS",s.optInt("certHours")+" ч");
            kv(l,"Тихие часы",s.optBoolean("quiet")?s.optInt("quietFrom")+":00 — "+s.optInt("quietTo")+":00":"Выключены");
            kv(l,"Важность",new String[]{"Все","От обычной","Только высокая"}[s.optInt("level",1)]);
            if(online){gap(l,14);add(l,button("Изменить правила",6,false,()->rules(s)));}
        }
        heading(body,"Доверенные устройства");
        JSONArray devices=array(snapshot,"devices");
        for(int i=0;i<devices.length();i++){
            JSONObject d=devices.optJSONObject(i);String id=d.optString("id");boolean self=id.equals(api.id());
            String type=d.optString("role");
            LinearLayout a=surface(body);add(a,label((self?"Этот телефон":"agent".equals(type)?"Агент Windows":"observer".equals(type)?"Служба загрузки":"Телефон")+" · "+id.substring(0,6)));
            gap(a,7);add(a,hint("В сети последний раз "+when(d.optLong("seen"))));
            if(!self&&online){
                gap(a,10);add(a,button("Отозвать доступ",-1,false,()->confirm("Отозвать доступ?",
                    "Потребуется новое сопряжение.",()->send("revoke",obj("id",id),"Доступ отозван"))));
            }
        }
        add(body,button("Заблокировать Пульт",8,true,this::lock));gap(body,11);
        add(body,button("Удалить подключение",-1,false,()->confirm("Удалить ключи телефона?",
          "После сброса отзовите доступ на VPS. Для входа нужен новый код.",()->{api.forget();lock();})));
        gap(body,19);TextView version=hint("Пульт для Android · 0.1.1");version.setGravity(Gravity.CENTER);add(body,version);
    }
    void rules(JSONObject s){
        ScrollView scroll=new ScrollView(this);LinearLayout l=col();scroll.addView(l);pad(l,20,11);
        String[] keys={"ram","disk","offline","failure","certHours","quietFrom","quietTo"};
        String[] titles={"Память, % (40–100)","Диск, % (40–100)","Потеря связи, с (60–1800)","Сбой, с (60–1800)",
                         "Сертификат, ч (6–720)","Тишина с (0–23)","До (0–23)"};
        EditText[] fields=new EditText[keys.length];
        for(int i=0;i<keys.length;i++){
            LinearLayout r=row();add(l,r);grow(r,text(titles[i],14,ink,false));
            EditText input=field("",s.optString(keys[i]));input.setInputType(2);fields[i]=input;
            r.addView(input,dp(80),WRAP);gap(l,7);
        }
        CheckBox cb=new CheckBox(this);cb.setText("Включить тихие часы");cb.setChecked(s.optBoolean("quiet"));add(l,cb);
        gap(l,10);add(l,hint("Важность уведомлений"));gap(l,5);
        Spinner level=new Spinner(this);level.setAdapter(new ArrayAdapter<>(this,android.R.layout.simple_spinner_dropdown_item,
                new String[]{"Все","От обычной","Только высокая"}));
        level.setSelection(s.optInt("level"));add(l,level);
        dialog=new AlertDialog.Builder(this).setTitle("Правила уведомлений").setView(scroll).setNegativeButton("Отмена",null)
           .setPositiveButton("Сохранить",(d,w)->{
               JSONObject changes=obj("quiet",cb.isChecked(),"level",level.getSelectedItemPosition());
               try{for(int i=0;i<keys.length;i++)changes.put(keys[i],Integer.parseInt(fields[i].getText().toString()));}
               catch(Exception e){toast("Проверьте все значения");return;}
               send("settings",obj("settings",changes),"Правила сохранены");
           }).show();
    }
    final class Plot extends View {
        JSONArray points;long end;int step,range;
        Plot(JSONArray a,int s,long e,int h){super(Pages.this);points=a;end=e;step=s;range=h;}
        @Override public void onDraw(Canvas canvas){
            Paint p=new Paint(Paint.ANTI_ALIAS_FLAG);p.setTextSize(dp(11));p.setStrokeCap(Paint.Cap.ROUND);
            int x0=dp(32),w=getWidth()-x0-dp(5),top=dp(9),height=getHeight()-top-dp(23);
            for(int i=0;i<3;i++){
                float y=top+height*i/2f;p.setColor(muted);canvas.drawText(""+(100-i*50),1,y+dp(4),p);
                p.setStrokeWidth(dp(1));p.setColor(track);canvas.drawLine(x0,y,x0+w,y,p);
            }
            int[] colors={blue,green,c(0x865bd5,0xc0a1ff)};String[] keys={"cpu","ram","disk"};
            for(int i=0;i<3;i++){
                p.setColor(colors[i]);p.setStrokeWidth(dp(2));float x=0,y=0;long last=0;
                for(int k=0;k<points.length();k++){
                    JSONObject val=points.optJSONObject(k);long ts=val.optLong("t");
                    float nx=x0+w*Math.max(0,1-(end-ts)/(3600f*range)),ny=top+height*(1-(float)val.optDouble(keys[i])/100);
                    if(last!=0&&ts-last<=step*1.5)canvas.drawLine(x,y,nx,ny,p);
                    else canvas.drawCircle(nx,ny,dp(2),p);
                    if(k==points.length()-1)canvas.drawCircle(nx,ny,dp(3),p);
                    x=nx;y=ny;last=ts;
                }
            }
            p.setColor(muted);String format=range==168?"dd MMM":"HH:mm";
            canvas.drawText(time(end-range*3600,format),x0,getHeight()-dp(2),p);
            String right=time(end,format);canvas.drawText(right,x0+w-p.measureText(right),getHeight()-dp(2),p);
        }
    }
}
