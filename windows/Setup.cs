using Microsoft.Win32;
using System;
using System.Threading;
using System.Diagnostics;
using System.Drawing;
using System.IO;
using System.Windows.Forms;
using Map=System.Collections.Generic.Dictionary<string,object>;
namespace Pult {
internal static class Setup {
    const string Auto=@"Software\Microsoft\Windows\CurrentVersion\Run";
    const string Uninstall=@"Software\Microsoft\Windows\CurrentVersion\Uninstall\Pult";
    static string Quoted { get {return "\""+Agent.AppPath+"\"";} }
    static string Shortcut {get {return Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.Programs),"Пульт.lnk");}}
    static void StartAgent(){
        Process.Start(new ProcessStartInfo(Agent.AppPath,"--agent"){WorkingDirectory=Agent.Home,UseShellExecute=false});
    }
    static void Stop() {
        try {
            using(var signal=EventWaitHandle.OpenExisting(@"Local\Pult.Stop.v1"))signal.Set();
            using(var mutex=Mutex.OpenExisting(@"Local\Pult.Agent.v1")){
                try {if(!mutex.WaitOne(23000))throw new IOException();}catch(AbandonedMutexException){}
                mutex.ReleaseMutex();
            }
        } catch(WaitHandleCannotBeOpenedException){}
    }
    static void Install(Map account) {
        Directory.CreateDirectory(Agent.Home);
        string current=Application.ExecutablePath;
        Stop();
        if(!String.Equals(Agent.AppPath,current,StringComparison.OrdinalIgnoreCase)) {
            for(int i=0;;i++) {
                try {Agent.Atomic(Agent.AppPath,File.ReadAllBytes(current));break;}
                catch(IOException){if(i>15)throw;Thread.Sleep(250);}
            }
        }
        if(account!=null)Agent.Save(Agent.Device,account);
        using(var run=Registry.CurrentUser.CreateSubKey(Auto))run.SetValue("Pult",Quoted+" --agent");
        using(var key=Registry.CurrentUser.CreateSubKey(Uninstall)) {
            key.SetValue("DisplayName","Пульт · агент Windows");
            key.SetValue("DisplayVersion",Agent.Version);
            key.SetValue("UninstallString",Quoted+" --uninstall");
            key.SetValue("DisplayIcon",Agent.AppPath);
            key.SetValue("InstallLocation",Agent.Home);
        }
        try {
            dynamic shell=Activator.CreateInstance(Type.GetTypeFromProgID("WScript.Shell"));
            dynamic link=shell.CreateShortcut(Shortcut);
            link.TargetPath=Agent.AppPath;link.WorkingDirectory=Agent.Home;link.Save();
        } catch {}
        StartAgent();
    }
    static void Remove(){
        if(MessageBox.Show("Остановить агент и удалить настройки, ключ и журнал с этого ноутбука? На сервере отзовите устройство.","Пульт",
          MessageBoxButtons.YesNo,MessageBoxIcon.Warning,MessageBoxDefaultButton.Button2)!=DialogResult.Yes)return;
        Stop();
        using(var run=Registry.CurrentUser.OpenSubKey(Auto,true))if(run!=null)run.DeleteValue("Pult",false);
        Registry.CurrentUser.DeleteSubKeyTree(Uninstall,false);
        File.Delete(Shortcut);
        File.Delete(Agent.FileIn("manual-updates.flag"));
        foreach(var f in new[]{"device.bin","github.json","receipt.bin","notepad.bin","paint.bin","status.log"})
            foreach(var ext in new[]{"",".tmp"})File.Delete(Agent.FileIn(f+ext));
        if(!String.Equals(Agent.AppPath,Application.ExecutablePath,StringComparison.OrdinalIgnoreCase))File.Delete(Agent.AppPath);
        else {
            // The currently running image cannot be deleted until this window closes.
            string temp=Path.Combine(Path.GetTempPath(),"Pult-removed-"+Guid.NewGuid().ToString("N")+".exe");
            try{File.Move(Agent.AppPath,temp);}catch(IOException){}
        }
        MessageBox.Show("Автозапуск, ключ и настройки удалены. Остатки файлов можно удалить после выхода.","Пульт");
    }
    internal static int Start(string[] args) {
        if(args.Length==1 && args[0]=="--uninstall"){Remove();return 0;}
        if(args.Length==1 && args[0]=="--stop"){Stop();return 0;}
        if(args.Length==1 && args[0]=="--install-stdin") {
            using(var r=new StreamReader(Console.OpenStandardInput(),System.Text.Encoding.UTF8)) {
                string address=r.ReadLine(),passcode=r.ReadLine();
                Install(Agent.Pair(address,passcode));
            }
            return 0;
        }
        if(args.Length==1 && args[0]=="--update-local" && File.Exists(Agent.Device)){Install(null);return 0;}
        if(args.Length!=0)return 2;
        bool existing=File.Exists(Agent.Device);
        bool inPlace=String.Equals(Application.ExecutablePath,Agent.AppPath,StringComparison.OrdinalIgnoreCase);
        var win=new Form{Text="Пульт  "+Agent.Version,StartPosition=FormStartPosition.CenterScreen,MaximizeBox=false,
          FormBorderStyle=FormBorderStyle.FixedDialog,ClientSize=new Size(508,364),BackColor=Color.FromArgb(245,248,251),
          Font=new Font("Segoe UI",10),AutoScaleMode=AutoScaleMode.Dpi};
        win.Controls.Add(new Label{Text=existing?"Агент на ноутбуке":"Подключить ноутбук",Font=new Font("Segoe UI Semibold",19),
            AutoSize=true,Location=new Point(24,18)});
        win.Controls.Add(new Label{Text=existing?"Работает в фоне после входа в Windows.":"Нужны адрес Пульта и одноразовый код для агента.",
            AutoSize=true,Location=new Point(28,66)});
        var status=new Label{Location=new Point(28,208),Size=new Size(450,66),ForeColor=Color.FromArgb(52,86,109)};
        var url=new TextBox{Location=new Point(30,112),Width=442,Text="https://",Font=new Font("Segoe UI",12)};
        var code=new TextBox{Location=new Point(30,158),Width=442,UseSystemPasswordChar=true,MaxLength=24,Font=url.Font};
        if(existing) {
            var journal=new TextBox{Location=new Point(30,105),Size=new Size(444,94),Multiline=true,ReadOnly=true,
                ScrollBars=ScrollBars.Vertical,BackColor=Color.White};
            if(File.Exists(Agent.FileIn("status.log")))journal.Text=File.ReadAllText(Agent.FileIn("status.log"));
            win.Shown+=(s,e)=>{journal.SelectionStart=journal.Text.Length;journal.ScrollToCaret();};
            win.Controls.Add(journal);
            string flag=Agent.FileIn("manual-updates.flag");
            var auto=new CheckBox{Text="Автообновление",Location=new Point(28,220),Size=new Size(205,38),Checked=!File.Exists(flag)};
            auto.CheckedChanged+=(s,e)=>{if(auto.Checked)File.Delete(flag);else File.WriteAllText(flag,"manual");};
            var check=new Button{Text="Проверить обновления",Location=new Point(250,220),Size=new Size(220,38)};
            check.Click+=(s,e)=>{
                check.Enabled=false;
                System.Threading.Tasks.Task.Run(()=>{
                    string result;
                    try{result=Updates.Check(true);}catch{result="Не удалось проверить обновление";}
                    if(!win.IsDisposed)win.BeginInvoke((Action)(()=>{check.Enabled=true;MessageBox.Show(result,"Пульт");}));
                });
            };
            win.Controls.Add(auto);win.Controls.Add(check);status.Visible=false;
        } else {
            win.Controls.Add(url);win.Controls.Add(code);status.Text="На VPS выполните  ~/.local/bin/pult pair agent";
        }
        var primary=new Button{Text=existing?(inPlace?"Перезапустить":"Обновить агент"):"Установить",FlatStyle=FlatStyle.Flat,
           BackColor=Color.FromArgb(24,86,222),ForeColor=Color.White,Location=new Point(30,283),Size=new Size(230,49)};
        var cancel=new Button{Text=existing?"Удалить":"Отмена",Location=new Point(281,283),Size=new Size(190,49)};
        primary.Click+=(s,e)=>{
            primary.Enabled=cancel.Enabled=false;
            status.Text="Подключение…";win.Refresh();
            try {
                Install(existing?null:Agent.Pair(url.Text,code.Text));
                MessageBox.Show("Агент запущен. При следующем входе в Windows он запустится автоматически.","Пульт");
                win.Close();
            } catch(Exception ex) {
                status.Text="Проверьте HTTPS и код сопряжения. "+ex.GetType().Name;
                primary.Enabled=cancel.Enabled=true;
            }
        };
        cancel.Click+=(s,e)=>{if(existing)Remove();win.Close();};
        win.Controls.Add(primary);win.Controls.Add(cancel);win.Controls.Add(status);
        Application.Run(win);return 0;
    }
}
}
