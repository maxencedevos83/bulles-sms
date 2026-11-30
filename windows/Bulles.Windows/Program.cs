namespace Bulles.Windows;

internal static class Program
{
    [STAThread]
    private static void Main(string[] args)
    {
        // Une seule fenêtre Bulles : un second lancement ramène la première au premier plan.
        using var mutex = new Mutex(true, @"Local\BullesPourWindows", out var first);
        if (!first)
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

        ApplicationConfiguration.Initialize();
        var minimized = args.Contains("--minimized");
        Application.Run(new MainForm(minimized));
        GC.KeepAlive(mutex);
    }
}
