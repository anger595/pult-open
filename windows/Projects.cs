using System;
using System.IO;
using System.Threading;
using System.Diagnostics;
using System.Text.RegularExpressions;
using Map=System.Collections.Generic.Dictionary<string,object>;
namespace Pult {
internal static class Projects {
    static readonly object gate=new object();
    static Map last;
    static long until=0;
    public static void Start() {
        if(!File.Exists(Agent.FileIn("github.json")))return;
        var worker = new Thread(Poll);
        worker.IsBackground=true;
        worker.Start();
    }
    public static void Attach(Map data) {
        lock(gate) {
            if(last!=null && Agent.Now()<until)data["github"]=last;
        }
    }
    // Only the local computer owner can configure repositories or the CLI location.
    static void Poll() {
        while(true) {
            try {
                var file=Agent.Parse(File.ReadAllText(Agent.FileIn("github.json")));
                string gh=Path.GetFullPath((string)file["path"]);
                var info=new Map();
                if(Path.GetFileName(gh).ToLowerInvariant()!="gh.exe" || !File.Exists(gh))return;
                foreach(string repo in (System.Collections.IEnumerable)file["repos"]) {
                    if(!Regex.IsMatch(repo,@"\A[A-Za-z0-9][A-Za-z0-9-]{0,38}/[A-Za-z0-9][A-Za-z0-9_.-]{0,80}\z")) continue;
                    string path="api repos/"+repo;
                    string releases=Read(gh,path+"/releases?per_page=10 --jq \"[.[]|select(.draft==false and .prerelease==false)][0] | if . then [.tag_name,.published_at]|@tsv else 0 end\"");
                    string build=Read(gh,path+"/actions/runs?per_page=1 --jq \".workflow_runs[0].conclusion // .workflow_runs[0].status // 0\"");
                    var item=new Map();
                    if(releases=="0")item["noRelease"]=true;
                    if(releases!=null && releases.Contains("\t")) {
                        var parts=releases.Split('\t');
                        item["tag"]=parts[0];item["published"]=parts[1];
                    }
                    if(build!=null)item["build"]=build=="0"?"none":build;
                    if(item.Count>0)info[repo]=item;
                }
                lock(gate){last=info;until=Agent.Now()+80;}
            } catch { Agent.Log("Нет данных GitHub CLI"); }
            Thread.Sleep(TimeSpan.FromMinutes(45));
        }
    }
    static string Read(string gh,string args) {
        var spec=new ProcessStartInfo(gh,args);
        spec.UseShellExecute=false; spec.CreateNoWindow=true;
        spec.RedirectStandardOutput=true;
        spec.EnvironmentVariables["GH_PROMPT_DISABLED"]="1";
        spec.EnvironmentVariables["GH_NO_UPDATE_NOTIFIER"]="1";
        spec.WorkingDirectory=Agent.Home;
        using(var p=Process.Start(spec)) {
            if(!p.WaitForExit(16000)){p.Kill();return null;}
            return p.ExitCode==0?p.StandardOutput.ReadToEnd().Trim():null;
        }
    }
}
}
