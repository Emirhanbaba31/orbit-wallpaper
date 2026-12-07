// Orbit: lightweight video wallpaper. Video plays in a window parented to the desktop's
// WorkerW layer (behind icons) using MediaElement, which decodes through Media Foundation (GPU).
using System;
using System.Collections.Generic;
using System.Diagnostics;
using System.Globalization;
using System.IO;
using System.Linq;
using System.Runtime.InteropServices;
using System.Text;
using System.Threading;
using System.Windows;
using System.Windows.Controls;
using System.Windows.Input;
using System.Windows.Interop;
using System.Windows.Markup;
using System.Windows.Media;
using System.Windows.Media.Imaging;
using System.Windows.Shapes;
using System.Windows.Threading;
using Microsoft.Win32;
using Forms = System.Windows.Forms;
using Drawing = System.Drawing;

namespace Orbit
{
    static class Native
    {
        [StructLayout(LayoutKind.Sequential)] public struct RECT { public int Left, Top, Right, Bottom; }
        delegate bool EnumProc(IntPtr h, IntPtr l);

        [DllImport("user32.dll", CharSet = CharSet.Unicode)] static extern IntPtr FindWindow(string cls, string name);
        [DllImport("user32.dll", CharSet = CharSet.Unicode)] static extern IntPtr FindWindowEx(IntPtr parent, IntPtr after, string cls, string name);
        [DllImport("user32.dll")] static extern IntPtr SendMessageTimeout(IntPtr h, uint msg, IntPtr w, IntPtr l, uint flags, uint timeout, out IntPtr result);
        [DllImport("user32.dll")] static extern bool EnumWindows(EnumProc f, IntPtr l);
        [DllImport("user32.dll")] static extern int GetWindowLong(IntPtr h, int i);
        [DllImport("user32.dll")] static extern int SetWindowLong(IntPtr h, int i, int v);
        [DllImport("user32.dll")] static extern bool SetLayeredWindowAttributes(IntPtr h, uint key, byte alpha, uint flags);
        [DllImport("user32.dll")] static extern bool GetWindowRect(IntPtr h, out RECT r);
        [DllImport("user32.dll")] public static extern bool IsWindow(IntPtr h);
        [DllImport("user32.dll")] static extern bool IsZoomed(IntPtr h);
        [DllImport("user32.dll")] static extern bool IsIconic(IntPtr h);
        [DllImport("user32.dll")] static extern IntPtr GetForegroundWindow();
        [DllImport("user32.dll")] static extern uint GetWindowThreadProcessId(IntPtr h, out uint pid);
        [DllImport("user32.dll", CharSet = CharSet.Unicode)] static extern int GetClassName(IntPtr h, StringBuilder sb, int max);
        [DllImport("user32.dll", CharSet = CharSet.Unicode)] static extern bool SystemParametersInfo(uint action, uint param, StringBuilder pv, uint flags);

        public static IntPtr GetWorkerW()
        {
            IntPtr progman = FindWindow("Progman", null), r;
            // 0x052C asks Explorer to create the WorkerW layer that sits between wallpaper and icons
            SendMessageTimeout(progman, 0x052C, IntPtr.Zero, IntPtr.Zero, 0, 1000, out r);
            IntPtr worker = FindWindowEx(progman, IntPtr.Zero, "WorkerW", null); // Windows 11 24H2+
            if (worker != IntPtr.Zero) return worker;
            EnumWindows((h, l) =>
            {
                if (FindWindowEx(h, IntPtr.Zero, "SHELLDLL_DefView", null) != IntPtr.Zero)
                    worker = FindWindowEx(IntPtr.Zero, h, "WorkerW", null);
                return true;
            }, IntPtr.Zero);
            return worker;
        }

        // Child window of WorkerW covering the primary monitor, hosting WPF content.
        // Since 24H2 Progman has no redirection surface, so a child only gets pixels on screen if it is
        // layered. Needs the Windows 8+ entry in app.manifest, otherwise Windows silently drops the flag.
        public static HwndSource CreateWallpaper(IntPtr worker)
        {
            RECT p; GetWindowRect(worker, out p);
            // shortcut: covers the primary monitor only; multi-monitor needs one window per Screen
            var b = Forms.Screen.PrimaryScreen.Bounds;
            var src = new HwndSource(new HwndSourceParameters("Orbit Wallpaper")
            {
                ParentWindow = worker,
                WindowStyle = 0x40000000 | 0x10000000 | 0x04000000 | 0x02000000, // CHILD|VISIBLE|CLIPSIBLINGS|CLIPCHILDREN
                PositionX = b.Left - p.Left,
                PositionY = b.Top - p.Top,
                Width = b.Width,
                Height = b.Height
            });
            // WPF strips WS_EX_LAYERED from children (a pre-Win8 rule) in WM_STYLECHANGING; keep it set.
            src.AddHook(KeepLayered);
            SetWindowLong(src.Handle, -20, GetWindowLong(src.Handle, -20) | 0x80000);
            SetLayeredWindowAttributes(src.Handle, 0, 255, 2);
            return src;
        }

        static readonly HwndSourceHook KeepLayered = (IntPtr h, int msg, IntPtr w, IntPtr l, ref bool handled) =>
        {
            if (msg == 0x7C && (int)w == -20) // WM_STYLECHANGING, GWL_EXSTYLE: STYLESTRUCT.styleNew at offset 4
            {
                Marshal.WriteInt32(l, 4, Marshal.ReadInt32(l, 4) | 0x80000);
                handled = true;
            }
            return IntPtr.Zero;
        };

        // Re-applies the current static wallpaper so the desktop repaints after our window leaves.
        public static void RefreshDesktop()
        {
            var sb = new StringBuilder(260);
            SystemParametersInfo(0x73, (uint)sb.Capacity, sb, 0); // SPI_GETDESKWALLPAPER
            SystemParametersInfo(0x14, 0, sb, 0);                 // SPI_SETDESKWALLPAPER, no ini write
        }

        // True when a foreign window is maximized or fullscreen on the primary monitor (video invisible anyway).
        public static bool DesktopCovered()
        {
            IntPtr fg = GetForegroundWindow();
            if (fg == IntPtr.Zero || IsIconic(fg)) return false;
            var sb = new StringBuilder(64); GetClassName(fg, sb, sb.Capacity);
            string cls = sb.ToString();
            if (cls == "Progman" || cls == "WorkerW" || cls == "Shell_TrayWnd") return false;
            uint pid; GetWindowThreadProcessId(fg, out pid);
            if (pid == (uint)Process.GetCurrentProcess().Id) return false;
            var scr = Forms.Screen.FromHandle(fg);
            if (!scr.Primary) return false;
            if (IsZoomed(fg)) return true;
            RECT r; GetWindowRect(fg, out r); var b = scr.Bounds;
            return r.Left <= b.Left && r.Top <= b.Top && r.Right >= b.Right && r.Bottom >= b.Bottom;
        }
    }

    class Settings
    {
        readonly string path;
        readonly Dictionary<string, string> d = new Dictionary<string, string>();

        public Settings(string path)
        {
            this.path = path;
            if (!File.Exists(path)) return;
            foreach (var line in File.ReadAllLines(path))
            {
                int i = line.IndexOf('=');
                if (i > 0) d[line.Substring(0, i)] = line.Substring(i + 1);
            }
        }
        public string Get(string k, string def) { string v; return d.TryGetValue(k, out v) ? v : def; }
        public bool Bool(string k, bool def) { return Get(k, def ? "1" : "0") == "1"; }
        public int Int(string k, int def) { int v; return int.TryParse(Get(k, ""), out v) ? v : def; }
        public void Set(string k, object v) { d[k] = v is bool ? ((bool)v ? "1" : "0") : Convert.ToString(v, CultureInfo.InvariantCulture); }
        public void Save()
        {
            Directory.CreateDirectory(System.IO.Path.GetDirectoryName(path));
            File.WriteAllLines(path, d.Select(p => p.Key + "=" + p.Value));
        }
    }

    class Core
    {
        static readonly string[] Exts = { ".mp4", ".m4v", ".mov", ".mkv", ".webm", ".avi", ".wmv" };
        const string RunKey = @"Software\Microsoft\Windows\CurrentVersion\Run";

        Settings cfg;
        Window ui;
        HwndSource wall;
        MediaElement media;
        Forms.NotifyIcon tray;
        Forms.ToolStripMenuItem pauseItem;
        Drawing.Icon icon;
        bool autoPaused;

        string Video { get { return cfg.Get("video", ""); } }
        bool HasVideo { get { return Video != "" && File.Exists(Video); } }
        bool Enabled { get { return cfg.Bool("enabled", false); } }
        bool Paused { get { return cfg.Bool("paused", false); } }
        bool Muted { get { return cfg.Bool("muted", true); } }
        int Vol { get { return cfg.Int("volume", 40); } }

        [STAThread]
        static int Main(string[] args)
        {
            if (args.Contains("--selftest")) return SelfTest();
            bool first;
            var mutex = new Mutex(true, "Orbit.Wallpaper.Single", out first);
            var showEvt = new EventWaitHandle(false, EventResetMode.AutoReset, "Orbit.Wallpaper.Show");
            if (!first) { showEvt.Set(); return 0; } // already running: ask it to show its window

            var app = new Application { ShutdownMode = ShutdownMode.OnExplicitShutdown };
            var core = new Core();
            ThreadPool.RegisterWaitForSingleObject(showEvt, (s, t) => app.Dispatcher.BeginInvoke(new Action(core.ShowUi)), null, -1, false);
            app.Startup += (s, e) => core.Start(!args.Contains("--tray"));
            app.Run();
            GC.KeepAlive(mutex);
            return 0;
        }

        static int SelfTest()
        {
            string tmp = System.IO.Path.Combine(System.IO.Path.GetTempPath(), "orbit-selftest.ini");
            var s = new Settings(tmp);
            s.Set("video", @"C:\a=b.mp4"); s.Set("muted", true); s.Set("volume", 55); s.Save();
            var s2 = new Settings(tmp); File.Delete(tmp);
            if (s2.Get("video", "") != @"C:\a=b.mp4" || !s2.Bool("muted", false) || s2.Int("volume", 0) != 55) return 1;
            return Native.GetWorkerW() == IntPtr.Zero ? 2 : 0;
        }

        void Start(bool showUi)
        {
            cfg = new Settings(System.IO.Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.ApplicationData), "Orbit", "settings.ini"));
            BuildTray();
            if (Enabled && HasVideo) StartWall();
            var timer = new DispatcherTimer { Interval = TimeSpan.FromSeconds(1.5) };
            timer.Tick += (s, e) => Watch();
            timer.Start();
            if (showUi) ShowUi();
            Refresh();
        }

        // ---------- wallpaper ----------

        void StartWall()
        {
            IntPtr worker = Native.GetWorkerW();
            if (worker == IntPtr.Zero) return;
            media = new MediaElement
            {
                LoadedBehavior = MediaState.Manual,
                UnloadedBehavior = MediaState.Manual,
                Stretch = Stretch.UniformToFill,
                Source = new Uri(Video)
            };
            RenderOptions.SetBitmapScalingMode(media, BitmapScalingMode.LowQuality);
            media.MediaEnded += (s, e) => { media.Position = TimeSpan.Zero; media.Play(); };
            media.MediaFailed += (s, e) =>
            {
                cfg.Set("enabled", false); cfg.Save();
                StopWall();
                Notify("Video açılamadı: " + e.ErrorException.Message);
            };
            wall = Native.CreateWallpaper(worker);
            wall.RootVisual = new Border { Background = Brushes.Black, Child = media };
            ApplyVolume();
            Apply();
        }

        void StopWall()
        {
            if (wall == null) { Refresh(); return; }
            media.Close();
            wall.Dispose();
            wall = null; media = null;
            Native.RefreshDesktop();
            Refresh();
        }

        void Apply()
        {
            if (media != null)
            {
                if (Paused || autoPaused) media.Pause(); else media.Play();
            }
            Refresh();
        }

        void ApplyVolume()
        {
            if (media == null) return;
            media.IsMuted = Muted;
            media.Volume = Vol / 100.0;
        }

        void Watch()
        {
            // Explorer restart destroys WorkerW and our child window with it: rebuild.
            if (wall != null && !Native.IsWindow(wall.Handle)) { wall = null; media = null; }
            if (wall == null && Enabled && HasVideo) StartWall();
            bool cover = cfg.Bool("autopause", true) && Native.DesktopCovered();
            if (cover != autoPaused) { autoPaused = cover; Apply(); }
        }

        void TogglePause()
        {
            if (wall == null) return;
            cfg.Set("paused", !Paused); cfg.Save();
            Apply();
        }

        void SetVideo(string path)
        {
            cfg.Set("video", path); cfg.Set("paused", false); cfg.Set("enabled", true); cfg.Save();
            if (wall != null) { media.Source = new Uri(path); Apply(); }
            else StartWall();
            LoadPreview();
            Refresh();
        }

        void Exit()
        {
            cfg.Save();
            if (ui != null) ui.Close();
            StopWall();
            tray.Visible = false;
            tray.Dispose();
            Application.Current.Shutdown();
        }

        // ---------- tray ----------

        void BuildTray()
        {
            icon = MakeIcon();
            tray = new Forms.NotifyIcon { Icon = icon, Text = "Orbit", Visible = true };
            var menu = new Forms.ContextMenuStrip();
            menu.Items.Add("Aç", null, (s, e) => ShowUi());
            pauseItem = new Forms.ToolStripMenuItem("Duraklat", null, (s, e) => TogglePause());
            menu.Items.Add(pauseItem);
            menu.Items.Add(new Forms.ToolStripSeparator());
            menu.Items.Add("Çıkış", null, (s, e) => Exit());
            tray.ContextMenuStrip = menu;
            tray.MouseClick += (s, e) => { if (e.Button == Forms.MouseButtons.Left) ShowUi(); };
        }

        void Notify(string msg) { tray.ShowBalloonTip(4000, "Orbit", msg, Forms.ToolTipIcon.None); }

        static Stream IconStream() { return typeof(Core).Assembly.GetManifestResourceStream("orbit.ico"); }

        static Drawing.Icon MakeIcon()
        {
            using (var s = IconStream()) return new Drawing.Icon(s, Forms.SystemInformation.SmallIconSize);
        }

        static bool AutoStart
        {
            get { using (var k = Registry.CurrentUser.OpenSubKey(RunKey)) return k != null && k.GetValue("Orbit") != null; }
            set
            {
                using (var k = Registry.CurrentUser.CreateSubKey(RunKey))
                {
                    if (value) k.SetValue("Orbit", "\"" + Process.GetCurrentProcess().MainModule.FileName + "\" --tray");
                    else k.DeleteValue("Orbit", false);
                }
            }
        }

        // ---------- settings window (created on demand, destroyed on close to free memory) ----------

        T Find<T>(string name) where T : class { return ui == null ? null : ui.FindName(name) as T; }

        void ShowUi()
        {
            if (ui != null)
            {
                if (ui.WindowState == WindowState.Minimized) ui.WindowState = WindowState.Normal;
                ui.Activate();
                return;
            }
            using (var s = typeof(Core).Assembly.GetManifestResourceStream("Ui.xaml")) ui = (Window)XamlReader.Load(s);
            var w = ui;
            using (var ico = IconStream()) w.Icon = BitmapFrame.Create(ico, BitmapCreateOptions.None, BitmapCacheOption.OnLoad);
            var preview = Find<MediaElement>("Preview");
            w.Closed += (s, e) => { preview.Close(); cfg.Save(); ui = null; };
            w.KeyDown += (s, e) => { if (e.Key == Key.Escape) w.Close(); };

            Find<Button>("MinBtn").Click += (s, e) => w.WindowState = WindowState.Minimized;
            Find<Button>("CloseBtn").Click += (s, e) => w.Close();
            Find<Button>("QuitBtn").Click += (s, e) => Exit();
            Find<Button>("PickBtn").Click += (s, e) => Pick();
            Find<Button>("PlayBtn").Click += (s, e) =>
            {
                if (wall != null) { TogglePause(); return; }
                cfg.Set("enabled", true); cfg.Set("paused", false); cfg.Save();
                StartWall();
                if (wall == null) Notify("Masaüstü katmanı bulunamadı.");
                Refresh();
            };
            Find<Button>("StopBtn").Click += (s, e) => { cfg.Set("enabled", false); cfg.Save(); StopWall(); };

            var vol = Find<Slider>("Volume");
            vol.Value = Vol;
            Find<TextBlock>("VolText").Text = Vol + "%";
            vol.ValueChanged += (s, e) =>
            {
                cfg.Set("volume", (int)vol.Value);
                Find<TextBlock>("VolText").Text = (int)vol.Value + "%";
                ApplyVolume();
            };
            vol.IsEnabled = !Muted;

            var mute = Find<CheckBox>("MuteSw");
            mute.IsChecked = Muted;
            RoutedEventHandler onMute = (s, e) => { cfg.Set("muted", mute.IsChecked == true); cfg.Save(); vol.IsEnabled = !Muted; ApplyVolume(); };
            mute.Checked += onMute; mute.Unchecked += onMute;

            var auto = Find<CheckBox>("AutoPauseSw");
            auto.IsChecked = cfg.Bool("autopause", true);
            RoutedEventHandler onAuto = (s, e) => { cfg.Set("autopause", auto.IsChecked == true); cfg.Save(); Watch(); };
            auto.Checked += onAuto; auto.Unchecked += onAuto;

            var boot = Find<CheckBox>("AutostartSw");
            boot.IsChecked = AutoStart;
            RoutedEventHandler onBoot = (s, e) => AutoStart = boot.IsChecked == true;
            boot.Checked += onBoot; boot.Unchecked += onBoot;

            w.DragOver += (s, e) => { e.Effects = DroppedVideo(e) != null ? DragDropEffects.Copy : DragDropEffects.None; e.Handled = true; };
            w.Drop += (s, e) => { var f = DroppedVideo(e); if (f != null) SetVideo(f); };

            var host = Find<Border>("PreviewHost");
            host.SizeChanged += (s, e) => host.Clip = new RectangleGeometry(new Rect(e.NewSize), 6, 6);
            preview.MediaOpened += (s, e) =>
            {
                preview.Pause(); // one still frame is enough for a preview
                var dur = preview.NaturalDuration.HasTimeSpan ? preview.NaturalDuration.TimeSpan : TimeSpan.Zero;
                preview.Position = TimeSpan.FromSeconds(Math.Min(1, dur.TotalSeconds / 2));
                var meta = Find<TextBlock>("FileMeta");
                if (meta != null) meta.Text = preview.NaturalVideoWidth + " × " + preview.NaturalVideoHeight + "  ·  " + dur.ToString(dur.TotalHours >= 1 ? @"h\:mm\:ss" : @"m\:ss");
            };

            Stars(Find<Canvas>("Stars"));
            LoadPreview();
            Refresh();
            w.Show();
            w.Activate();
        }

        static string DroppedVideo(DragEventArgs e)
        {
            var files = e.Data.GetData(DataFormats.FileDrop) as string[];
            if (files == null || files.Length == 0) return null;
            return Exts.Contains(System.IO.Path.GetExtension(files[0]).ToLowerInvariant()) ? files[0] : null;
        }

        void Pick()
        {
            var dlg = new OpenFileDialog
            {
                Title = "Video seç",
                Filter = "Video|" + string.Join(";", Exts.Select(x => "*" + x)) + "|Tüm dosyalar|*.*"
            };
            if (dlg.ShowDialog(ui) == true) SetVideo(dlg.FileName);
        }

        static void Stars(Canvas c)
        {
            var rnd = new Random(7); // fixed seed: same sky every time
            for (int i = 0; i < 170; i++)
            {
                double size = rnd.NextDouble() < 0.9 ? 1 : 2;
                var e = new Ellipse { Width = size, Height = size, Fill = Brushes.White, Opacity = 0.12 + rnd.NextDouble() * 0.6 };
                Canvas.SetLeft(e, rnd.NextDouble() * 900);
                Canvas.SetTop(e, rnd.NextDouble() * 600);
                c.Children.Add(e);
            }
        }

        void LoadPreview()
        {
            var p = Find<MediaElement>("Preview");
            if (p == null) return;
            bool has = HasVideo;
            Find<UIElement>("Empty").Visibility = has ? Visibility.Collapsed : Visibility.Visible;
            Find<UIElement>("Caption").Visibility = has ? Visibility.Visible : Visibility.Collapsed;
            Find<TextBlock>("FileName").Text = has ? System.IO.Path.GetFileName(Video) : "";
            Find<TextBlock>("FileMeta").Text = "";
            p.Close();
            p.Source = has ? new Uri(Video) : null;
            if (has) p.Play();
        }

        void Refresh()
        {
            bool live = wall != null;
            bool playing = live && !Paused && !autoPaused;
            if (pauseItem != null) { pauseItem.Text = Paused ? "Devam et" : "Duraklat"; pauseItem.Enabled = live; }
            if (ui == null) return;

            string status = !HasVideo ? "VİDEO SEÇİLMEDİ"
                : !live ? "KAPALI"
                : Paused ? "DURAKLATILDI"
                : autoPaused ? "BEKLEMEDE  ·  MASAÜSTÜ KAPALI, KAYNAK KULLANMIYOR"
                : "OYNATILIYOR";
            Find<TextBlock>("StatusText").Text = status;
            Find<Ellipse>("StatusDot").Fill = playing ? Brushes.White : Brushes.Transparent;
            var play = Find<Button>("PlayBtn");
            play.Content = !live ? "Duvar kağıdı yap" : Paused ? "Devam et" : "Duraklat";
            play.IsEnabled = HasVideo;
            Find<Button>("StopBtn").IsEnabled = live;
        }
    }
}
