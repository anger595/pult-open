package ru.pult.personal;

import android.content.Context;
import android.content.SharedPreferences;
import android.security.keystore.*;
import android.util.Base64;
import org.json.*;
import java.net.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.security.*;
import java.util.UUID;
import javax.crypto.*;
import javax.crypto.spec.*;
import javax.net.ssl.HttpsURLConnection;

final class Api {
    static final String MAIN="pult.owner.1", NOTIFY="pult.notify.1", CACHE="pult.cache.1";
    final SharedPreferences prefs;
    Api(Context ctx){prefs=ctx.getSharedPreferences("private",Context.MODE_PRIVATE);}
    static JSONObject obj(Object... pairs) {
        JSONObject o=new JSONObject();
        try {for(int i=0;i<pairs.length;i+=2)o.put((String)pairs[i],pairs[i+1]);}
        catch(JSONException e){throw new IllegalArgumentException();}
        return o;
    }
    static String b64(byte[] arr){return Base64.encodeToString(arr,Base64.NO_WRAP);}
    static byte[] un64(String value){return Base64.decode(value,Base64.NO_WRAP);}
    static KeyStore store() throws Exception {
        KeyStore ks=KeyStore.getInstance("AndroidKeyStore");ks.load(null);return ks;
    }
    static SecretKey load(String name)throws Exception {
        return (SecretKey)store().getKey(name,null);
    }
    static int auth(){return KeyProperties.AUTH_BIOMETRIC_STRONG | KeyProperties.AUTH_DEVICE_CREDENTIAL;}
    static void put(String alias,String data,boolean interactive) throws Exception {
        byte[] key=un64(data);
        if(key.length!=32)throw new GeneralSecurityException();
        KeyProtection.Builder policy=new KeyProtection.Builder(KeyProperties.PURPOSE_SIGN)
                .setDigests(KeyProperties.DIGEST_SHA256);
        if(interactive)policy.setUserAuthenticationRequired(true).setUserAuthenticationParameters(300,auth());
        try {
            store().setEntry(alias,new KeyStore.SecretKeyEntry(new SecretKeySpec(key,"HmacSHA256")),policy.build());
        } finally {java.util.Arrays.fill(key,(byte)0);}
    }
    boolean paired(){return prefs.contains("id");}
    String id(){return prefs.getString("id","");}
    String url(){return prefs.getString("url","");}
    static String clean(String input)throws Exception {
        String base=input.trim();
        if(!base.startsWith("https://"))base="https://"+base;
        URI uri=new URI(base);
        if(uri.getHost()==null || uri.getRawUserInfo()!=null || uri.getRawFragment()!=null ||
           uri.getRawQuery()!=null || !uri.getPath().matches("/?") || !"https".equals(uri.getScheme()))
            throw new IOException("address");
        return "https://"+uri.getRawAuthority();
    }
    void pair(String endpoint,String passcode)throws Exception {
        if(paired())throw new IOException("paired");
        String base=clean(endpoint);
        String code=passcode.replaceAll("[-\\s]","").toUpperCase(java.util.Locale.US);
        if(!code.matches("[A-Z2-7]{16}"))throw new IOException("code");
        JSONObject reply=exchange(base,"pair",obj("code",code,"role","phone"));
        put(MAIN,reply.getString("key"),true);
        put(NOTIFY,reply.getString("alerts"),false);
        KeyGenerator kg=KeyGenerator.getInstance("AES","AndroidKeyStore");
        kg.init(new KeyGenParameterSpec.Builder(CACHE,KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setUserAuthenticationRequired(true).setUserAuthenticationParameters(300,auth()).build());
        kg.generateKey();
        if(!prefs.edit().putString("url",base).putString("id",reply.getString("id")).commit())throw new IOException();
    }
    void forget(){
        prefs.edit().remove("url").remove("id").remove("last").remove("cache").commit();
        try{for(String k:new String[]{MAIN,NOTIFY,CACHE})store().deleteEntry(k);}catch(Exception ignored){}
    }
    void save(JSONObject snapshot)throws Exception {
        Cipher cipher=Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.ENCRYPT_MODE,load(CACHE));
        String value=b64(cipher.getIV())+"."+b64(cipher.doFinal(snapshot.toString().getBytes(StandardCharsets.UTF_8)));
        prefs.edit().putString("cache",value).apply();
    }
    JSONObject cached()throws Exception {
        String[] parts=prefs.getString("cache","").split("\\.");
        if(parts.length!=2)return null;
        Cipher cipher=Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.DECRYPT_MODE,load(CACHE),new GCMParameterSpec(128,un64(parts[0])));
        return new JSONObject(new String(cipher.doFinal(un64(parts[1])),StandardCharsets.UTF_8));
    }
    JSONObject call(String route,JSONObject data)throws Exception {
        if(!paired())throw new IOException("unpaired");
        return exchange(url(),route,data);
    }
    private JSONObject exchange(String endpoint,String route,JSONObject data)throws Exception {
        String path="/v1/"+route;
        data.put("api",1);
        String raw=data.toString();
        byte[] bytes=raw.getBytes(StandardCharsets.UTF_8);
        HttpsURLConnection http=(HttpsURLConnection)new URL(endpoint+path).openConnection();
        try {
            http.setConnectTimeout(8000);http.setReadTimeout(12000);
            http.setInstanceFollowRedirects(false);http.setUseCaches(false);
            http.setRequestMethod("POST");http.setDoOutput(true);http.setFixedLengthStreamingMode(bytes.length);
            http.setRequestProperty("Content-Type","application/json");
            if(!"pair".equals(route)){
                String ts=Long.toString(System.currentTimeMillis()/1000),dev=id();
                String nonce=UUID.randomUUID().toString().replace("-","");
                Mac mac=Mac.getInstance("HmacSHA256");
                mac.init(load("alerts".equals(route)?NOTIFY:MAIN));
                String signed="v1\n"+path+"\n"+dev+"\n"+ts+"\n"+nonce+"\n"+raw;
                http.setRequestProperty("X-Sign",b64(mac.doFinal(signed.getBytes(StandardCharsets.UTF_8))));
                http.setRequestProperty("X-Time",ts);http.setRequestProperty("X-Device",dev);
                http.setRequestProperty("X-Nonce",nonce);
            }
            try(OutputStream stream=http.getOutputStream()){stream.write(bytes);}
            int status=http.getResponseCode();
            InputStream response=status==200?http.getInputStream():http.getErrorStream();
            if(response==null)throw new IOException("http"+status);
            ByteArrayOutputStream body=new ByteArrayOutputStream();
            try(InputStream input=response){
                byte[] buf=new byte[4096];int n;
                while((n=input.read(buf))!=-1) {
                    body.write(buf,0,n);if(body.size()>524288)throw new IOException("oversize");
                }
            }
            JSONObject object=new JSONObject(body.toString("UTF-8"));
            if(status!=200)throw new IOException(object.optString("error","http"+status));
            return object;
        } finally {http.disconnect();}
    }
}
