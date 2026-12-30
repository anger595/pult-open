using System;
using System.IO;
using System.Diagnostics;
using System.Linq;
using System.Threading;
using System.Runtime.InteropServices;
using System.Text.RegularExpressions;
using Map=System.Collections.Generic.Dictionary<string,object>;
namespace Pult {
internal static class Actions {
    [DllImport("user32.dll",SetLastError=true)] static extern bool LockWorkStation();
    static string Journal=Agent.FileIn("receipt.bin");
    static string[] Names={"notepad","paint"};
    static string Tool(string name) {return Path.Combine(Environment.SystemDirectory,name+".exe");}
    static string App(string arg) {return Tool(arg=="paint"?"mspaint":"notepad");}
    internal static string[] Allowed(){return Names.Where(n=>File.Exists(App(n))).ToArray();}
    internal static bool Valid(string action,string arg) {
        switch(action) {
            case "lock":case "shutdown":case "reboot":return arg=="";
            case "sleep":return new[]{"0","5","15","30","60","120"}.Contains(arg);
            case "start":case "stop":return Allowed().Contains(arg);
            default:return false;
        }
    }
    public static void Attach(Map data) {
        if(File.Exists(Journal)) {
            Map old=Agent.Load(Journal);
            if(!(bool)old["ack"])data["receipt"]=new Map{{"id",old["id"]},{"result",old["result"]}};
        }
    }
    // This write-ahead receipt survives restarts. A lost acknowledgement is retried, never the action.
    public static bool Receive(Map response) {
        Map old=File.Exists(Journal)?Agent.Load(Journal):null;
        if(old!=null && response.ContainsKey("ack") && (string)response["ack"]==(string)old["id"]) {
            old["ack"]=true;
            Agent.Save(Journal,old);
        }
        if(!response.ContainsKey("command")||response["command"]==null)return false;
        var cmd=(Map)response["command"];
        string id=(string)cmd["id"],action=(string)cmd["action"],arg=(string)cmd["arg"];
        if(!Regex.IsMatch(id,@"\A[a-f0-9]{32}\z"))return false;
        if(old!=null && id==(string)old["id"])return false;
        var pending=new Map{{"id",id},{"result","uncertain"},{"ack",false}};
        Agent.Save(Journal,pending);
        long left=Convert.ToInt64(cmd["expires"])-Agent.Now();
        try {
            pending["result"]=left<=0 || left>50?"expired":!Valid(action,arg)?"not_allowed":Execute(action,arg);
        } catch { pending["result"]="failed"; }
        Agent.Save(Journal,pending);
        Agent.Log(action+" · "+pending["result"]);
        return true;
    }
    static string FixedTool(string tool,string args) {
        var spec=new ProcessStartInfo(Tool(tool),args);
        spec.UseShellExecute=false; spec.CreateNoWindow=true;
        using(var p=Process.Start(spec))return p.WaitForExit(6000)&&p.ExitCode==0?"ok":"failed";
    }
    static string Execute(string action,string arg) {
        switch(action) {
            case "lock":return LockWorkStation()?"ok":"failed";
            case "sleep":
                if(FixedTool("powercfg","/change standby-timeout-ac "+arg)!="ok")return "failed";
                Map status=new Map();Metrics.ReadSleep(status);
                return status.ContainsKey("sleepAC") && Convert.ToInt32(status["sleepAC"])==int.Parse(arg)*60?"ok":"failed";
            case "reboot":case "shutdown":
                // /t 0 avoids implicit force-close. If the session ends first, the server reports missing acknowledgement.
                string flag=action=="reboot"?"/r":"/s";
                return Schedule(flag);
            case "start":
                using(var p=Process.Start(new ProcessStartInfo(App(arg)){UseShellExecute=false,WorkingDirectory=Environment.SystemDirectory})) {
                    Agent.Save(Agent.FileIn(arg+".bin"),new Map{{"pid",p.Id},{"time",p.StartTime.ToUniversalTime().Ticks}});
                    return "ok";
                }
            case "stop":
                string path=Agent.FileIn(arg+".bin");
                if(!File.Exists(path))return "not_running";
                var old=Agent.Load(path);
                try {
                    using(var p=Process.GetProcessById((int)old["pid"])) {
                        if(p.StartTime.ToUniversalTime().Ticks!=Convert.ToInt64(old["time"])||
                           !String.Equals(Path.GetFullPath(p.MainModule.FileName),App(arg),StringComparison.OrdinalIgnoreCase))
                            return "not_running";
                        if(!p.CloseMainWindow() || !p.WaitForExit(3000))return "user_input";
                        File.Delete(path);
                        return "ok";
                    }
                } catch(ArgumentException) { return "not_running"; }
            default:return "not_allowed";
        }
    }
    static string Schedule(string flag) {
        return FixedTool("shutdown",flag+" /t 0")=="ok"?"scheduled":"failed";
    }
}
}
