using System;
using System.IO;
using System.Net;
using System.Diagnostics;
using System.Threading;
using System.Security.Cryptography;
using System.Text;
using System.Text.RegularExpressions;
namespace Pult {
internal static class Updates {
    const string Base="https://github.com/anger595/pult-open/releases/";
    const string Public="<RSAKeyValue><Modulus>tJ6yg94cFRADGTvhOaFdRDVPbcQ0bWf65FaHSHVU9UKjw/S6aHmRg/PgOi8IwQl7/YZrd4oz1Hmf2PmoqUpeO3Od/jzvNXd1RiFgJ41knWZkTrahj84+cEs3ZYmkPuxvTs+PS27qW4YQnbK1mhnei9l6n20w7fRBl3oIJoVuUnUdIvxKh4jtBmhr5QRyukOWdCwcdqjG5jJCUN4HzO1oiWL4SknjcLEWCa8i9cOJYpma1A9Uq2QeSOWgIqIqcs7gakmv8g8B9nkj0iZkxn8GPXn6/KWoH04yYYsI8pPpvK7+NZa5FFOZwql7fy1UaKUBBBWKXUK5nsg9Lg/CL069rA6+0EYkW0cE2FfkpT+JaCuNMP2g/NOuPjTT2XxGLIkCc/qzSo2oSkzJ7ByZ2N3Ta8+op4p5XuZYRZgjmweXerIdIAZSKNVBJuXsP045LKJs8VfZonskJuyu7EgMHN/XVSRyEknc8MAfPbrfxjP/9ByNgeEAUtL9FIrfjDl1zmgZ</Modulus><Exponent>AQAB</Exponent></RSAKeyValue>";
    static byte[] Read(string path,int limit){
        var r=(HttpWebRequest)WebRequest.Create(Base+path);
        r.UserAgent="Pult-Windows/"+Agent.Version;
        r.Timeout=15000;r.ReadWriteTimeout=15000;
        using(var response=(HttpWebResponse)r.GetResponse())
        using(var input=response.GetResponseStream())
        using(var buffer=new MemoryStream()){
            if(response.StatusCode!=HttpStatusCode.OK || response.ResponseUri.Scheme!="https")throw new IOException();
            byte[] block=new byte[8192];
            int n;
            while((n=input.Read(block,0,block.Length))>0){
                if(buffer.Length+n>limit)throw new IOException();
                buffer.Write(block,0,n);
            }
            return buffer.ToArray();
        }
    }
    internal static string[] Verify(byte[] manifest,byte[] signature){
        using(var rsa=new RSACryptoServiceProvider(new CspParameters(24))){
            rsa.PersistKeyInCsp=false;
            rsa.FromXmlString(Public);
            if(!rsa.VerifyData(manifest,"SHA256",signature))throw new CryptographicException();
        }
        var m=Regex.Match(Encoding.ASCII.GetString(manifest),@"(?m)^([a-f0-9]{64})  Pult-Windows-([0-9]{1,5}\.[0-9]{1,5}\.[0-9]{1,5})\.exe$");
        if(!m.Success)throw new CryptographicException();
        return new[]{m.Groups[2].Value,m.Groups[1].Value};
    }
    internal static string Check(bool apply){
        var item=Verify(Read("latest/download/SHA256SUMS.txt",4096),Read("latest/download/SHA256SUMS.sig",512));
        string version=item[0];
        if(new Version(version)<=new Version(Agent.Version))return "Установлена актуальная версия";
        if(!apply)return version;
        byte[] exe=Read("download/v"+version+"/Pult-Windows-"+version+".exe",8388608);
        using(var hash=SHA256.Create()){
            if(BitConverter.ToString(hash.ComputeHash(exe)).Replace("-","").ToLowerInvariant()!=item[1])
                throw new CryptographicException();
        }
        string path=Agent.FileIn("Upgrade-"+version+".exe");
        Agent.Atomic(path,exe);
        if(new Version(FileVersionInfo.GetVersionInfo(path).FileVersion)!=new Version(version+".0"))
            throw new CryptographicException();
        Process.Start(new ProcessStartInfo(path,"--update-local"){UseShellExecute=false,CreateNoWindow=true,WorkingDirectory=Agent.Home});
        return "Запущено обновление "+version;
    }
    internal static void Start(){
        var t=new Thread(delegate(){
            Thread.Sleep(15000);
            while(true){
                try{
                    if(!File.Exists(Agent.FileIn("manual-updates.flag")))Agent.Log(Check(true));
                }catch(Exception e){Agent.Log("Обновление недоступно · "+e.GetType().Name);}
                Thread.Sleep(TimeSpan.FromHours(6));
            }
        });
        t.IsBackground=true;t.Start();
    }
}
}
