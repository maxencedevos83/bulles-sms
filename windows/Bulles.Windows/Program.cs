using System.Diagnostics;

namespace Bulles.Windows;

internal static class Program
{
    [STAThread]
    private static void Main(string[] args)
    {
        // Une seule fenêtre Bulles : relancer le même fichier ramène la fenêtre au premier plan.
        var mutex = new Mutex(true, @"Local\BullesPourWindows", out var first);
        if (!first)
        {
            if (!ReplaceOtherVersion())
            {
                try
                {
                    using var show = EventWaitHandle.OpenExisting(@"Local\BullesPourWindowsShow");
                    show.Set();
                }
                catch
                {
                    // L'autre instance se ferme : rien à faire.
                }
                return;
            }
            // L'ancienne version a été fermée : cette nouvelle version prend sa place.
            try
            {
                if (!mutex.WaitOne(TimeSpan.FromSeconds(10))) return;
            }
            catch (AbandonedMutexException)
            {
                // Mutex libéré par l'arrêt de l'ancienne version : il est à nous.
            }
        }

        ApplicationConfiguration.Initialize();
        var minimized = args.Contains("--minimized");
        Application.Run(new MainForm(minimized));
        GC.KeepAlive(mutex);
    }

    /// <summary>
    /// Une autre version de Bulles tourne encore (souvent cachée près de l'horloge après une mise à jour) :
    /// on la ferme pour que la nouvelle s'ouvre vraiment. Renvoie vrai si une autre version a été fermée.
    /// </summary>
    private static bool ReplaceOtherVersion()
    {
        var me = Environment.ProcessPath ?? "";
        var myVersion = FileVersionInfo.GetVersionInfo(me).FileVersion;
        var replaced = false;
        // Le nom du processus est celui du fichier (« Bulles-Windows », « Bulles-Windows (1) »…).
        foreach (var process in Process.GetProcesses().Where(p => p.ProcessName.StartsWith("Bulles", StringComparison.OrdinalIgnoreCase)))
        {
            try
            {
                if (process.Id == Environment.ProcessId) continue;
                var path = process.MainModule?.FileName ?? "";
                var version = File.Exists(path) ? FileVersionInfo.GetVersionInfo(path).FileVersion : null;
                if (string.Equals(path, me, StringComparison.OrdinalIgnoreCase) && version == myVersion) continue;
                process.Kill();
                process.WaitForExit(5000);
                replaced = true;
            }
            catch
            {
                // Processus déjà terminé ou inaccessible.
            }
        }
        return replaced;
    }
}
