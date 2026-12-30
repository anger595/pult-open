using System;
using System.IO;
using System.Threading;
using System.ServiceProcess;
using System.Security.Cryptography;
using System.Text;
using System.Diagnostics;
using Map=System.Collections.Generic.Dictionary<string,object>;
namespace Pult {
// The optional LocalService process has a separate, write-only telemetry key.
// It has no command polling, application interaction or GitHub integration.
internal sealed class Boot:ServiceBase {
    readonly ManualResetEvent stopping=new ManualResetEvent(false);
    Boot(){ServiceName="PultObserver";AutoLog=false;CanStop=true;}
    internal static void RunService(){ServiceBase.Run(new Boot());}
    protected override void OnStart(string[] args){
        var thread=new Thread(Observe);thread.IsBackground=true;thread.Start();
    }
    protected override void OnStop(){stopping.Set();}
    void Observe(){
        Metrics metrics=null;
        while(!stopping.WaitOne(1500)){
            int seconds=30;
            try {
                string key=Path.Combine(AppDomain.CurrentDomain.BaseDirectory,"observer.bin");
                var auth=Agent.Parse(Encoding.UTF8.GetString(ProtectedData.Unprotect(File.ReadAllBytes(key),
                    null,DataProtectionScope.LocalMachine)));
                if(metrics==null){metrics=new Metrics(true);if(stopping.WaitOne(1200))return;}
                Agent.Post(auth,"/v1/observer",new Map{{"metrics",metrics.Read()}});
                seconds=35;
            }catch{seconds=75;}
            if(stopping.WaitOne(seconds*1000))return;
        }
    }
}
}
