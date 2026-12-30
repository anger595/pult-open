package ru.pult.personal;

import android.content.*;
import android.content.pm.*;
import android.net.Uri;
import android.provider.Settings;
import android.widget.*;
import android.app.*;
import android.os.*;
import java.net.*;
import javax.net.ssl.HttpsURLConnection;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.security.*;
import java.security.Signature;
import java.security.spec.*;
import java.util.regex.*;
import java.util.concurrent.atomic.AtomicBoolean;

final class Updates {
    static final String BASE="https://github.com/anger595/pult-open/releases/";
    static final String PUBLIC_KEY="MIIBojANBgkqhkiG9w0BAQEFAAOCAY8AMIIBigKCAYEAtJ6yg94cFRADGTvhOaFdRDVPbcQ0bWf65FaHSHVU9UKjw/S6aHmRg/PgOi8IwQl7/YZrd4oz1Hmf2PmoqUpeO3Od/jzvNXd1RiFgJ41knWZkTrahj84+cEs3ZYmkPuxvTs+PS27qW4YQnbK1mhnei9l6n20w7fRBl3oIJoVuUnUdIvxKh4jtBmhr5QRyukOWdCwcdqjG5jJCUN4HzO1oiWL4SknjcLEWCa8i9cOJYpma1A9Uq2QeSOWgIqIqcs7gakmv8g8B9nkj0iZkxn8GPXn6/KWoH04yYYsI8pPpvK7+NZa5FFOZwql7fy1UaKUBBBWKXUK5nsg9Lg/CL069rA6+0EYkW0cE2FfkpT+JaCuNMP2g/NOuPjTT2XxGLIkCc/qzSo2oSkzJ7ByZ2N3Ta8+op4p5XuZYRZgjmweXerIdIAZSKNVBJuXsP045LKJs8VfZonskJuyu7EgMHN/XVSRyEknc8MAfPbrfxjP/9ByNgeEAUtL9FIrfjDl1zmgZAgMBAAE=";
    static final String VERSION="0.1.1";
    static final AtomicBoolean busy=new AtomicBoolean();
    static byte[] read(String suffix,int limit)throws Exception {
        HttpsURLConnection c=(HttpsURLConnection)new URL(BASE+suffix).openConnection();
        c.setConnectTimeout(12000);c.setReadTimeout(18000);
        c.setRequestProperty("User-Agent","Pult-Android/"+VERSION);
        try {
            if(c.getResponseCode()!=200)throw new IOException();
            try(InputStream in=c.getInputStream();ByteArrayOutputStream buf=new ByteArrayOutputStream()){
                byte[] block=new byte[8192];int n;
                while((n=in.read(block))!=-1){
                    if(buf.size()+n>limit)throw new IOException();
                    buf.write(block,0,n);
                }
                return buf.toByteArray();
            }
        }finally{c.disconnect();}
    }
    static String[] verify(byte[] list,byte[] sign)throws Exception{
        Signature rsa=Signature.getInstance("SHA256withRSA");
        rsa.initVerify(KeyFactory.getInstance("RSA").generatePublic(new X509EncodedKeySpec(java.util.Base64.getDecoder().decode(PUBLIC_KEY))));
        rsa.update(list);
        if(!rsa.verify(sign))throw new SignatureException();
        Matcher m=Pattern.compile("(?m)^([a-f0-9]{64})  Pult-Android-([0-9]{1,5}\\.[0-9]{1,5}\\.[0-9]{1,5})\\.apk$").matcher(new String(list,StandardCharsets.US_ASCII));
        if(!m.find())throw new SignatureException();
        return new String[]{m.group(2),m.group(1)};
    }
    static boolean newer(String ver,String old){
        String[] x=ver.split("\\."),y=old.split("\\.");
        for(int i=0;i<3;i++){int diff=Integer.parseInt(x[i])-Integer.parseInt(y[i]);if(diff!=0)return diff>0;}
        return false;
    }
    static String hash(byte[] bytes)throws Exception{
        StringBuilder b=new StringBuilder();
        for(byte v:MessageDigest.getInstance("SHA-256").digest(bytes))b.append(String.format(java.util.Locale.US,"%02x",v&255));
        return b.toString();
    }
    static File apk(Context ctx){return new File(ctx.getFilesDir(),"upgrade.apk");}
    static void check(Pages a,boolean manual){
        SharedPreferences prefs=a.api.prefs;
        long now=System.currentTimeMillis();
        if(!manual&&(!prefs.getBoolean("auto",true)||now-prefs.getLong("checked",0)<21600000L))return;
        if(!busy.compareAndSet(false,true)){if(manual)a.toast("Проверка уже идёт");return;}
        if(manual)a.toast("Проверяем релизы GitHub…");
        new Thread(()->{
            String msg;
            try{
                String[] entry=verify(read("latest/download/SHA256SUMS.txt",4096),read("latest/download/SHA256SUMS.sig",512));
                String next=entry[0];
                if(newer(next,VERSION)){
                    byte[] data=read("download/v"+next+"/Pult-Android-"+next+".apk",8388608);
                    if(!hash(data).equals(entry[1]))throw new SignatureException();
                    File tmp=new File(a.getFilesDir(),"staged.apk");
                    try(FileOutputStream stream=new FileOutputStream(tmp)){stream.write(data);}
                    PackageManager pm=a.getPackageManager();
                    PackageInfo info=pm.getPackageArchiveInfo(tmp.getAbsolutePath(),PackageManager.GET_SIGNING_CERTIFICATES);
                    PackageInfo self=pm.getPackageInfo(a.getPackageName(),PackageManager.GET_SIGNING_CERTIFICATES);
                    if(info==null||!self.packageName.equals(info.packageName)||!next.equals(info.versionName)
                        ||info.getLongVersionCode()<=self.getLongVersionCode()||!java.util.Arrays.equals(
                            info.signingInfo.getApkContentsSigners(),self.signingInfo.getApkContentsSigners()))throw new SignatureException();
                    if(!tmp.renameTo(apk(a)))throw new IOException();
                    prefs.edit().putString("ready",next).putString("checksum",entry[1]).apply();
                    msg="Обновление "+next+" готово. Откройте настройки Пульта.";
                } else msg="Установлена актуальная версия";
                prefs.edit().putLong("checked",now).apply();
            }catch(GeneralSecurityException e){msg="Не удалось проверить подпись обновления";}
            catch(Exception e){msg="Не удалось загрузить обновление с GitHub";}
            finally{busy.set(false);}
            final String result=msg;
            a.runOnUiThread(()->{
                if(a.isDestroyed()||!a.open)return;
                if(manual||result.startsWith("Обновление "))a.toast(result);
                if(a.page==5)a.render(true);
            });
        },"Pult-Updates").start();
    }
    static void install(Pages a){
        try{
            if(!a.getPackageManager().canRequestPackageInstalls()){
                a.startActivity(new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,Uri.parse("package:"+a.getPackageName())));
                return;
            }
            if(!newer(a.api.prefs.getString("ready",VERSION),VERSION)||
               !hash(java.nio.file.Files.readAllBytes(apk(a).toPath())).equals(a.api.prefs.getString("checksum","")))throw new SignatureException();
            a.startActivity(new Intent(Intent.ACTION_VIEW).setDataAndType(Uri.parse("content://ru.pult.personal.updates/upgrade.apk"),
                "application/vnd.android.package-archive").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION));
        }catch(Exception e){a.toast("Установка недоступна. Повторите проверку.");}
    }
}
