using System;
using System.IO;
using System.Net;
using System.Text;
using System.Threading;
using System.Security.Cryptography;
using System.Web.Script.Serialization;
using System.Windows.Forms;
using System.Linq;
using Map=System.Collections.Generic.Dictionary<string,object>;

[assembly:System.Reflection.AssemblyVersion("0.1.1.0")]
[assembly:System.Reflection.AssemblyTitle("Пульт")]
namespace Pult {
internal static class Agent {
    public const string Version="0.1.1";
    public static readonly string Home=Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData),"Pult");
    public static string FileIn(string name){return Path.Combine(Home,name);}
    public static readonly string AppPath=FileIn("Pult.exe");
    public static readonly string Device=FileIn("device.bin");
    public static long Now(){return DateTimeOffset.UtcNow.ToUnixTimeSeconds();}
    public static string Json(object o){return new JavaScriptSerializer().Serialize(o);}
    public static Map Parse(string s){return new JavaScriptSerializer().Deserialize<Map>(s);}
    public static void Atomic(string dest,byte[] content) {
        string tmp=dest+".tmp";
        using(var f=new FileStream(tmp,FileMode.Create,FileAccess.Write,FileShare.None)) {
            f.Write(content,0,content.Length); f.Flush(true);
        }
        if(File.Exists(dest)) File.Replace(tmp,dest,null);
        else File.Move(tmp,dest);
    }
    public static void Save(string dest, object obj) {
        Atomic(dest,ProtectedData.Protect(Encoding.UTF8.GetBytes(Json(obj)),null,DataProtectionScope.CurrentUser));
    }
    public static Map Load(string path) {
        return Parse(Encoding.UTF8.GetString(ProtectedData.Unprotect(File.ReadAllBytes(path),null,DataProtectionScope.CurrentUser)));
    }
    public static void Log(string text) {
        try {
            string path=FileIn("status.log");
            if(File.Exists(path) && new FileInfo(path).Length>32768)File.WriteAllText(path,"");
            File.AppendAllText(path,DateTime.Now.ToString("yyyy-MM-dd HH:mm:ss")+" "+text+Environment.NewLine);
        } catch { }
    }
    public static string Endpoint(string url) {
        Uri u;
        if(!Uri.TryCreate(url.Trim(),UriKind.Absolute,out u)||u.Scheme!="https"||u.UserInfo!=""||
           u.AbsolutePath!="/"||u.Fragment!=""||u.Query!=""||u.IsLoopback)
            throw new FormatException("Нужен адрес HTTPS без пути");
        return u.GetLeftPart(UriPartial.Authority);
    }
    public static Map Post(Map account,string path,Map data) {
        data["api"]=1;
        string raw=Json(data);
        byte[] body=Encoding.UTF8.GetBytes(raw);
        string url=Endpoint((string)account["url"]);
        var req=(HttpWebRequest)WebRequest.Create(url+path);
        req.Method="POST"; req.ContentType="application/json"; req.ContentLength=body.Length;
        req.Timeout=13000;req.ReadWriteTimeout=13000;req.AllowAutoRedirect=false;
        req.ServicePoint.Expect100Continue=false;
        if(path!="/v1/pair") {
            string dev=(string)account["id"], stamp=Now().ToString(), nonce=Guid.NewGuid().ToString("N");
            byte[] toSign=Encoding.UTF8.GetBytes("v1\n"+path+"\n"+dev+"\n"+stamp+"\n"+nonce+"\n"+raw);
            using(var h=new HMACSHA256(Convert.FromBase64String((string)account["key"]))) {
                req.Headers["X-Sign"]=Convert.ToBase64String(h.ComputeHash(toSign));
            }
            req.Headers["X-Time"]=stamp;req.Headers["X-Device"]=dev;req.Headers["X-Nonce"]=nonce;
        }
        using(Stream s=req.GetRequestStream())s.Write(body,0,body.Length);
        using(var resp=(HttpWebResponse)req.GetResponse()) {
            if(resp.StatusCode!=HttpStatusCode.OK || resp.ContentLength>65536 || resp.ContentLength<0) throw new IOException();
            using(var reader=new StreamReader(resp.GetResponseStream(),Encoding.UTF8)) return Parse(reader.ReadToEnd());
        }
    }
    public static Map Pair(string url,string code) {
        string address=Endpoint(url);
        var account=Post(new Map{{"url",address}},"/v1/pair",new Map{{"role","agent"},{"code",code.Replace("-","").Trim().ToUpperInvariant()}});
        if(Convert.FromBase64String((string)account["key"]).Length!=32) throw new IOException();
        account["url"]=address;
        return account;
    }
    static void Run() {
        bool first;
        using(var mutex=new Mutex(true,@"Local\Pult.Agent.v1",out first)) {
            if(!first)return;
            using(var stop=new EventWaitHandle(false,EventResetMode.AutoReset,@"Local\Pult.Stop.v1")) {
                var account=Load(Device);
                var monitor=new Metrics();
                Log("Агент "+Version+" запущен");
                int backoff=5;
                bool online=false;
                Projects.Start();
                Updates.Start();
                if(stop.WaitOne(1200))return;
                for(;;) {
                    int delay=20;
                    try {
                        var payload=new Map{{"metrics",monitor.Read()}};
                        Projects.Attach(payload);
                        Actions.Attach(payload);
                        var answer=Post(account,"/v1/agent",payload);
                        if(!online)Log("Связь установлена");
                        online=true; backoff=5;
                        if(Actions.Receive(answer))delay=1;
                    } catch(Exception ex) {
                        var web=ex as WebException;
                        var r=web==null ? null : web.Response as HttpWebResponse;
                        int status=r==null ? 0 : (int)r.StatusCode;
                        if(r!=null)r.Close();
                        if(online || backoff==5 || backoff==80)Log(status==401 || status==403 ?
                          "Доступ отклонён. Проверьте часы и сопряжение." : "Нет связи · "+ex.GetType().Name+" "+status);
                        online=false;
                        delay=backoff; backoff=Math.Min(120,backoff*2);
                    }
                    if(stop.WaitOne(delay*1000))break;
                }
                Log("Агент остановлен");
            }
        }
    }
    [STAThread] public static int Main(string[] args) {
        ServicePointManager.SecurityProtocol=SecurityProtocolType.Tls12;
        Application.EnableVisualStyles();
        try {
            if(args.Length==1 && args[0]=="--boot-observer"){ Boot.RunService();return 0; }
            if(args.Length==1 && args[0]=="--agent") { Run(); return 0; }
            if(args.Length==1 && args[0]=="--metrics") {
                var m=new Metrics();Thread.Sleep(1100);
                Console.WriteLine(Json(m.Read()));return 0;
            }
            return Setup.Start(args);
        } catch(Exception ex) {
            if(args.Length>0)Log("Ошибка запуска · "+ex.GetType().Name);
            else MessageBox.Show("Не удалось запустить Пульт. "+ex.GetType().Name,"Пульт");
            return 1;
        }
    }
}
}
