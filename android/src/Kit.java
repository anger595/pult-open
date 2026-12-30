package ru.pult.personal;

import android.app.*;
import android.content.res.*;
import android.graphics.*;
import android.graphics.drawable.*;
import android.view.*;
import android.widget.*;
import android.util.*;
import android.os.*;
import org.json.*;
import java.util.*;
import java.text.SimpleDateFormat;

abstract class Kit extends Activity {
    int bg,card,ink,muted,blue,pale,track,green,good,red,bad,orange,warm,border;
    boolean dark;
    static final int WHITE=0xffffffff;
    static final int MATCH=-1, WRAP=-2;
    static final int[] symbols={
        R.drawable.g0,R.drawable.g1,R.drawable.g2,R.drawable.g3,R.drawable.g4,R.drawable.g5,R.drawable.g6,R.drawable.g7,R.drawable.g8,R.drawable.g9,R.drawable.g10,R.drawable.g11,R.drawable.g12,R.drawable.g13,R.drawable.g14,R.drawable.g15,R.drawable.g16,R.drawable.g17,R.drawable.g18,R.drawable.g19
    };
    void palette(int theme) {
        dark=theme==2 || (theme==0 && (getResources().getConfiguration().uiMode&48)==32);
        setTheme(dark?R.style.Dark:R.style.App);
        bg=c(0xf1f4f9,0x0d1320);card=c(0xffffff,0x192132);ink=c(0x15213b,0xf0f4fc);
        muted=c(0x5d6e88,0xabbad0);blue=c(0x2157dc,0x98b8ff);pale=c(0xe8efff,0x253c67);
        border=c(0xe6eaf3,0x2a364b);track=c(0xe6edf7,0x333e53);
        green=c(0x087856,0x61e1b5);good=c(0xe1f8ef,0x153e37);
        red=c(0xbc354d,0xff93a2);bad=c(0xffebee,0x4a2633);
        orange=c(0x985608,0xffc474);warm=c(0xfff3d9,0x47351f);
    }
    int c(int light,int night){return 0xff000000|(dark?night:light);}
    int dp(float v){return Math.round(v*getResources().getDisplayMetrics().density);}
    void pad(View v,int x,int y){v.setPadding(dp(x),dp(y),dp(x),dp(y));}
    LinearLayout box(boolean horizontal) {
        LinearLayout l=new LinearLayout(this);
        l.setOrientation(horizontal?LinearLayout.HORIZONTAL:LinearLayout.VERTICAL);
        if(horizontal)l.setGravity(Gravity.CENTER_VERTICAL);
        return l;
    }
    LinearLayout col(){return box(false);}
    LinearLayout row(){return box(true);}
    GradientDrawable rounded(int fill,float radius){
        GradientDrawable d=new GradientDrawable();d.setColor(fill);d.setCornerRadius(dp(radius));return d;
    }
    void touch(View v,Runnable fn){
        Drawable base=v.getBackground();
        if(base==null)base=rounded(Color.TRANSPARENT,13);
        v.setBackground(new RippleDrawable(ColorStateList.valueOf(0x273b74fa),base,rounded(WHITE,13)));
        v.setOnClickListener(t->fn.run());v.setFocusable(true);
    }
    void add(LinearLayout p,View child){p.addView(child,new LinearLayout.LayoutParams(MATCH,WRAP));}
    void fit(LinearLayout p,View child){p.addView(child,new LinearLayout.LayoutParams(WRAP,WRAP));}
    void grow(LinearLayout p,View child){p.addView(child,new LinearLayout.LayoutParams(0,WRAP,1));}
    void gap(LinearLayout p,int n){
        boolean h=p.getOrientation()==LinearLayout.HORIZONTAL;
        p.addView(new Space(this),new LinearLayout.LayoutParams(h?dp(n):1,h?1:dp(n)));
    }
    void line(LinearLayout box){
        gap(box,12);View v=new View(this);v.setBackgroundColor(border);box.addView(v,MATCH,dp(1));gap(box,12);
    }
    TextView text(String s,float size,int color,boolean bold){
        TextView t=new TextView(this);t.setText(s);t.setTextSize(size);t.setTextColor(color);t.setIncludeFontPadding(false);
        t.setTypeface(Typeface.create(bold?"sans-serif-medium":"sans-serif",Typeface.NORMAL));
        t.setLineSpacing(dp(2),1);return t;
    }
    TextView hint(String s){return text(s,13,muted,false);}
    TextView label(String s){return text(s,16,ink,true);}
    TextView badge(String s,int tone){
        int fg=tone==1?green:tone==2?red:tone==3?orange:muted;
        int fill=tone==1?good:tone==2?bad:tone==3?warm:bg;
        TextView v=text(s,12,fg,true);pad(v,10,5);v.setBackground(rounded(fill,30));return v;
    }
    View glyph(int n,int color,int size){
        ImageView v=new ImageView(this);
        v.setImageResource(symbols[n]);v.setColorFilter(color);
        v.setMinimumWidth(dp(size));v.setMinimumHeight(dp(size));
        v.setMaxHeight(dp(size));v.setMaxWidth(dp(size));v.setAdjustViewBounds(true);
        return v;
    }
    LinearLayout icon(int n,int color,int fill,int size,int padding){
        LinearLayout l=row();pad(l,padding,padding);l.setBackground(rounded(fill,13));fit(l,glyph(n,color,size));return l;
    }
    LinearLayout button(String title,int index,boolean strong,Runnable fn){
        LinearLayout b=row();b.setGravity(Gravity.CENTER);pad(b,11,13);b.setMinimumHeight(dp(47));
        int fg=strong?WHITE:blue;
        b.setBackground(rounded(strong?0xff255ce8:pale,14));
        if(index>=0){fit(b,glyph(index,fg,18));gap(b,7);}
        TextView t=text(title,14,fg,true);t.setGravity(Gravity.CENTER);fit(b,t);touch(b,fn);return b;
    }
    LinearLayout surface(LinearLayout p){
        LinearLayout l=col();l.setBackground(rounded(card,21));pad(l,17,17);
        add(p,l);gap(p,12);return l;
    }
    LinearLayout heading(LinearLayout p,String title){
        gap(p,8);LinearLayout l=row();grow(l,text(title,19,ink,true));add(p,l);gap(p,12);return l;
    }
    void kv(LinearLayout p,String k,String v) {
        gap(p,9);LinearLayout l=row();grow(l,text(k,14,muted,false));gap(l,8);
        TextView t=text(v,14,ink,true);t.setMaxWidth(dp(201));t.setGravity(Gravity.END);fit(l,t);add(p,l);
    }
    EditText field(String hint,String value){
        EditText v=new EditText(this);v.setSingleLine(true);v.setTextSize(15);v.setTextColor(ink);
        v.setHintTextColor(muted);v.setHint(hint);v.setText(value);v.setBackground(rounded(bg,12));
        pad(v,13,13);return v;
    }
    void segments(LinearLayout p,String[] options,int selected,java.util.function.IntConsumer callback){
        LinearLayout l=row();l.setBackground(rounded(bg,14));pad(l,3,3);
        for(int i=0;i<options.length;i++) {
            int idx=i;TextView v=text(options[i],13,i==selected?blue:muted,true);pad(v,3,10);
            v.setGravity(Gravity.CENTER);v.setMinimumHeight(dp(39));v.setBackground(rounded(i==selected?card:0,11));
            touch(v,()->callback.accept(idx));grow(l,v);
        }add(p,l);
    }
    static String time(long seconds,String pattern){
        return seconds<=0?"нет данных":new SimpleDateFormat(pattern,new Locale("ru")).format(new Date(seconds*1000));
    }
    static String when(long ts){return time(ts,"dd MMM, HH:mm");}
    static String fmt(double v){
        return Math.abs(v-Math.round(v))<0.05?String.valueOf(Math.round(v)):String.format(new Locale("ru"),"%.1f",v);
    }
    static String mb(long m){return m>=1024?fmt(m/1024.0)+" ГБ":m+" МБ";}
    static String speed(double n){return n>1048576?fmt(n/1048576)+" МБ/с":fmt(n/1024)+" КБ/с";}
    static String duration(long t){return (t>=86400?t/86400+" д ":"")+t%86400/3600+" ч "+t%3600/60+" мин";}
    static String pct(JSONObject o,String k){return o==null||o.isNull(k)?"—":Math.round(o.optDouble(k))+"%";}
    static JSONArray array(JSONObject o,String key){JSONArray a=o==null?null:o.optJSONArray(key);return a==null?new JSONArray():a;}
    static String str(JSONObject o,String k){return o==null||o.isNull(k)?"нет данных":o.optString(k);}
    static String temp(JSONObject pc,String k){return pc.isNull(k)?"нет датчика":pc.optInt(k)+" °C";}
    static String sleep(JSONObject pc,String k){return pc.isNull(k)?"—":pc.optInt(k)==0?"никогда":pc.optInt(k)/60+" мин";}
    static long now(){return System.currentTimeMillis()/1000;}
    void toast(String message){Toast.makeText(this,message,Toast.LENGTH_LONG).show();}
    static String error(Exception e){
        if(e instanceof javax.net.ssl.SSLException)return "Сертификат HTTPS не прошёл проверку";
        if(e instanceof java.security.GeneralSecurityException)return "Требуется повторная разблокировка";
        switch(String.valueOf(e.getMessage())){
            case "unauthorized":case "forbidden":return "Доступ отклонён. Проверьте устройство на VPS";
            case "clock":return "Проверьте время на телефоне";
            case "pair_failed":case "code":return "Код неверный, использован или истёк";
            case "slow_down":case "http429":return "Слишком много запросов. Повторите позже";
            case "offline":return "Нет связи с агентом";
            case "busy":return "Команда уже отправлена. Подождите";
            case "expired":return "Время подтверждения истекло";
            case "invalid":return "Проверьте введённые данные";
            case "exists":return "Проект с таким именем уже есть";
            case "address":return "Проверьте адрес сервера";
            case "api_version":return "Обновите приложение";
            default:return "Нет связи с сервером";
        }
    }
}
