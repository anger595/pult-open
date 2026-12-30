using System;
using System.Collections.Generic;
using System.Globalization;
using System.Linq;
using System.Diagnostics;
using System.IO;
using System.Management;
using System.Net.NetworkInformation;
using System.Runtime.InteropServices;
using System.Windows.Forms;
using Map = System.Collections.Generic.Dictionary<string,object>;

namespace Pult {
internal sealed class Metrics {
    [StructLayout(LayoutKind.Sequential)]
    struct Memory {
        public uint Size, Load;
        public ulong Total, Available, Swap, FreeSwap, Virtual, FreeVirtual, Ext;
    }
    [DllImport("kernel32.dll")] static extern bool GlobalMemoryStatusEx(ref Memory data);
    [DllImport("kernel32.dll")] static extern bool GetSystemTimes(out long idle, out long kernel, out long user);
    [DllImport("kernel32.dll")] static extern ulong GetTickCount64();
    [DllImport("powrprof.dll")] static extern uint PowerGetActiveScheme(IntPtr unused, out IntPtr plan);
    [DllImport("powrprof.dll")] static extern uint PowerReadACValueIndex(IntPtr root,IntPtr plan,ref Guid sub,ref Guid setting,out uint value);
    [DllImport("powrprof.dll")] static extern uint PowerReadDCValueIndex(IntPtr root,IntPtr plan,ref Guid sub,ref Guid setting,out uint value);
    [DllImport("kernel32.dll")] static extern IntPtr LocalFree(IntPtr p);

    long prevIdle,prevTime,prevRx,prevTx;
    long ticks;
    Dictionary<int,long> cpuTicks = new Dictionary<int,long>();
    int? gpu, cpuTemp;
    DateTime sensorsDue = DateTime.MinValue;
    const int MB = 1048576;

    internal static void ReadSleep(Map result) {
        IntPtr plan;
        if(PowerGetActiveScheme(IntPtr.Zero,out plan)!=0) return;
        try {
            var group = new Guid("238c9fa8-0aad-41ed-83f4-97be242c8f20");
            var idle = new Guid("29f6c1db-86da-48c5-9fdb-f2b67b1f44da");
            uint seconds;
            if(PowerReadACValueIndex(IntPtr.Zero,plan,ref group,ref idle,out seconds)==0 && seconds<=604800)
                result["sleepAC"]=seconds;
            if(PowerReadDCValueIndex(IntPtr.Zero,plan,ref group,ref idle,out seconds)==0 && seconds<=604800)
                result["sleepDC"]=seconds;
        } finally { LocalFree(plan); }
    }

    static int? CpuSensor() {
        try {
            using(var s = new ManagementObjectSearcher(@"root\LibreHardwareMonitor",
                "SELECT Name, Value FROM Sensor WHERE SensorType='Temperature' AND Name='CPU Package'"))
            using(var sensors = s.Get()) {
                foreach(ManagementObject sensor in sensors) using(sensor){
                    int n=Convert.ToInt32(sensor["Value"]);
                    if(n>0 && n<=125) return n;
                }
            }
        } catch { }
        return null;
    }
    static int? GpuSensor() {
        try {
            string tool = Path.Combine(Environment.SystemDirectory,"nvidia-smi.exe");
            if (!File.Exists(tool)) return null;
            var info = new ProcessStartInfo(tool,"--query-gpu=temperature.gpu --format=csv,noheader,nounits -i 0");
            info.CreateNoWindow=true; info.UseShellExecute=false; info.RedirectStandardOutput=true;
            using(var proc=Process.Start(info)) {
                if(!proc.WaitForExit(3500)) {proc.Kill();return null;}
                int n;
                if(proc.ExitCode==0 && int.TryParse(proc.StandardOutput.ReadLine(),out n) && n>0 && n<=130) return n;
            }
        } catch { }
        return null;
    }

    List<Map> Top(double interval) {
        var list=new List<Map>();
        var next=new Dictionary<int,long>();
        foreach(var p in Process.GetProcesses()) using(p) {
            try {
                if (p.Id==0 || p.Id==4) continue;
                long used=p.TotalProcessorTime.Ticks,last;
                next[p.Id]=used;
                double percent=cpuTicks.TryGetValue(p.Id,out last)?
                    (used-last)/100000.0/interval/Environment.ProcessorCount:0;
                list.Add(new Map{{"name",p.ProcessName},{"mb",p.WorkingSet64/MB},
                   {"cpu",Math.Round(Math.Max(0,Math.Min(100,percent)),1)}});
            } catch { }
        }
        cpuTicks=next;
        return list.OrderByDescending(row=>(double)row["cpu"]).ThenByDescending(row=>(long)row["mb"]).Take(4)
                .Union(list.OrderByDescending(row=>(long)row["mb"]).Take(4)).ToList();
    }

    static long[] Traffic() {
        long rx=0,tx=0;
        foreach(var nic in NetworkInterface.GetAllNetworkInterfaces()) {
            if(nic.OperationalStatus!=OperationalStatus.Up || nic.NetworkInterfaceType==NetworkInterfaceType.Loopback
                || nic.NetworkInterfaceType==NetworkInterfaceType.Tunnel) continue;
            try {
                var info=nic.GetIPStatistics();
                rx+=info.BytesReceived;
                tx+=info.BytesSent;
            } catch {}
        }
        return new long[]{rx,tx};
    }

    readonly bool observer;
    public Metrics(bool observer=false) {
        this.observer=observer;
        long kernel,user;
        GetSystemTimes(out prevIdle,out kernel,out user);
        prevTime=kernel+user;
        var traffic=Traffic();
        prevRx=traffic[0];prevTx=traffic[1];
        ticks=Stopwatch.GetTimestamp();
        if(!observer)Top(1);
    }

    public Map Read() {
        long t=Stopwatch.GetTimestamp();
        double elapsed=Math.Max(.01,(t-ticks)/(double)Stopwatch.Frequency);
        long idle,kernel,user;
        if(!GetSystemTimes(out idle,out kernel,out user)) throw new IOException();
        long total=kernel+user;
        double cpu=100.0-100.0*(idle-prevIdle)/Math.Max(1L,total-prevTime);
        prevTime=total; prevIdle=idle; ticks=t;
        var mem=new Memory();mem.Size=(uint)Marshal.SizeOf(mem);
        if(!GlobalMemoryStatusEx(ref mem)) throw new IOException();
        var net=Traffic();
        var result=new Map{
            {"version",Agent.Version},{"uptime",GetTickCount64()/1000},
            {"cpu",Math.Round(Math.Max(0,Math.Min(100,cpu)),1)},
            {"ramTotal",mem.Total/MB},{"ramFree",mem.Available/MB},{"ram",mem.Load},
            {"rx",(long)Math.Max(0,(net[0]-prevRx)/elapsed)},{"tx",(long)Math.Max(0,(net[1]-prevTx)/elapsed)},
            {"processes",observer?new List<Map>():Top(elapsed)},{"apps",observer?new string[0]:Actions.Allowed()}
        };
        prevRx=net[0];prevTx=net[1];
        var disks=new List<Map>();
        foreach(var drive in DriveInfo.GetDrives()) {
            try {
                if(drive.DriveType!=DriveType.Fixed || !drive.IsReady) continue;
                disks.Add(new Map{{"name",drive.Name.Substring(0,2)},{"total",drive.TotalSize/MB},
                    {"free",drive.AvailableFreeSpace/MB}});
            } catch {}
        }
        result.Add("disks",disks);
        var sys=new DriveInfo(Path.GetPathRoot(Environment.SystemDirectory));
        result["diskTotal"]=sys.TotalSize/MB; result["diskFree"]=sys.AvailableFreeSpace/MB;
        result["disk"]=Math.Round(100.0-100.0*sys.AvailableFreeSpace/sys.TotalSize,1);
        PowerStatus power=SystemInformation.PowerStatus;
        if(power.PowerLineStatus!=PowerLineStatus.Unknown)result["ac"]=power.PowerLineStatus==PowerLineStatus.Online;
        if((power.BatteryChargeStatus & BatteryChargeStatus.NoSystemBattery)==0 && power.BatteryLifePercent>=0 && power.BatteryLifePercent<=1)
            result.Add("battery",Math.Round(power.BatteryLifePercent*100));
        ReadSleep(result);
        if(!observer&&DateTime.UtcNow>=sensorsDue) {
            cpuTemp=CpuSensor();
            gpu=power.PowerLineStatus==PowerLineStatus.Online?GpuSensor():null;
            sensorsDue=DateTime.UtcNow.AddMinutes(2);
        }
        if(cpuTemp.HasValue) result.Add("cpuTemp",cpuTemp.Value);
        if(gpu.HasValue && power.PowerLineStatus==PowerLineStatus.Online) result.Add("gpuTemp",gpu.Value);
        return result;
    }
}
}
