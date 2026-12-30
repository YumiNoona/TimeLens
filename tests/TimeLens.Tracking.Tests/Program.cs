using TimeLens.Api;
using Microsoft.Data.Sqlite;
using TimeLens.Api.Services;
using TimeLens.Api.Dtos;
using TimeLens.TrayApp.Services;
using TimeLens.TrayApp.Watchers;
using Xunit;

[Collection("Tracking integration")]
public sealed class TrackingRegressionTests
{
[Fact]
public async Task TrackingApiAndLocalDayRegressions()
{
var root = Path.Combine(Path.GetTempPath(), "TimeLens-tracking-" + Guid.NewGuid().ToString("N"));
Directory.CreateDirectory(root);
try
{
    {
        var settings = new AppSettings { BlockProtectionEnabled = true, BlockExitProtection = true };
        Check(!BlockExitPolicy.RequiresUnlock(settings), "A saved password must not protect an empty blocklist.");
        Check(!BlockExitPolicy.RequiresUnlock(settings with { FocusBlocklist = "[ ]" }), "Whitespace-only lists must allow exit.");
        var app = new BlockEntry("game.exe", "u", null);
        var site = new BlockEntry("example.com", "u", null, "notify");
        var expired = new BlockEntry("expired.com", "t", DateTime.UtcNow.AddHours(-1).ToString("o"));
        var timed = new BlockEntry("timer.com", "t", DateTime.UtcNow.AddHours(1).ToString("o"));
        foreach (var entry in new[] { app, site, timed })
        {
            var blocked = settings with { FocusBlocklist = BlockEntryHelper.Serialize([expired, entry]) };
            Check(BlockExitPolicy.RequiresUnlock(blocked), "A remaining app, site or future timer must protect exit, even with focus off.");
            Check(!BlockExitPolicy.RequiresUnlock(blocked with { BlockExitProtection = false }), "Exit option must be respected.");
            Check(!BlockExitPolicy.RequiresUnlock(blocked with { BlockProtectionEnabled = false }), "Unprotected blocks must allow exit.");
        }
        Check(!BlockExitPolicy.RequiresUnlock(settings with { FocusBlocklist = BlockEntryHelper.Serialize([expired]) }), "Expired timers must not prevent exit.");
        Check(BlockExitPolicy.RequiresUnlock(settings with { FocusBlocklist = "[\"game.exe\"]" }), "Legacy blocklists must still protect exit.");
        Check(!BlockExitPolicy.RequiresUnlock(settings with { FocusBlocklist = BlockEntryHelper.Serialize([new("timelens.exe", "u", null)]) }), "Excluded system targets must not prevent exit.");
    }
    Console.WriteLine("PASS: exit protection follows remaining block targets.");
    TimeLens.TrayApp.RuntimeDiagnostics.Initialize(root);
    using (var watcher = new WinEventWatcher())
    using (var input = new InputMonitor())
    {
        Action<string, string, int> badForeground = (_, _, _) => throw new IOException("Injected database failure");
        watcher.ForegroundChanged += badForeground;
        Check(!watcher.PublishForeground("test.exe", "", 1), "Foreground failures must be contained at the native boundary");
        watcher.ForegroundChanged -= badForeground;
        var received = false;
        watcher.ForegroundChanged += (_, _, _) => received = true;
        Check(watcher.PublishForeground("test.exe", "", 1) && received, "Tracking must continue after a callback failure");
        input.InputActivityTick += (_, _, _, _, _) => throw new IOException("Injected input failure");
        Check(!input.PublishInput(1, 1, 1, "test.exe"), "Timer subscriber failure must not terminate the process");
        Check(File.ReadAllText(Path.Combine(root, "runtime.log")).Contains("Injected database failure"), "Callback failures must have a persistent diagnostic");
    }
    var path = Path.Combine(root, "activity.db");
    DatabaseInitializer.Initialize(path);
    var start = DateTime.SpecifyKind(DateTime.Now.Date.AddDays(-3).AddHours(23), DateTimeKind.Local).ToUniversalTime();
    var clock = new FakeClock(start);
    using (var writer = new EventWriter(path, clock))
    {
        for (var i = 0; i <= 2160; i++)
        {
            clock.Now = start.AddSeconds(i * 5);
            writer.OpenAppEvent("Twinmotion.exe", "Project", 42, "active", "design");
        }
        Check(Scalar(path, "SELECT COUNT(*) FROM app_events") == 1, "Unchanged 3-hour session should be one durable row");
        Check(Math.Abs(Scalar(path, "SELECT (julianday(end_time)-julianday(start_time))*86400 FROM app_events") - 10800) < .01, "Three hours survive without foreground changes or shutdown");
        // Reinitialization models crash recovery while the latest checkpoint is durable.
        DatabaseInitializer.Initialize(path);
        Check(Math.Abs(Scalar(path, "SELECT (julianday(end_time)-julianday(start_time))*86400 FROM app_events") - 10800) < .01, "Startup must not truncate a long session");
        clock.Now = start.AddHours(5);
        writer.OpenAppEvent("Twinmotion.exe", "Project", 42, "active", "design");
        Check(Scalar(path, "SELECT COUNT(*) FROM app_events") == 2, "Unobserved gap must start another session");
        writer.CloseCurrentAppEvent();
        writer.StartIdleSpan("Twinmotion.exe", "input_idle");
        clock.Now = clock.Now.AddSeconds(5);
        writer.StartIdleSpan("Twinmotion.exe", "input_idle");
        writer.EndIdleSpan();
    }
    // Legacy SQLite-formatted ends use a space instead of T: valid duration must
    // survive bootstrap rather than being mistaken for a negative interval.
    var legacyPath = Path.Combine(root, "legacy.db");
    DatabaseInitializer.Initialize(legacyPath);
    using (var c = new SqliteConnection($"Data Source={legacyPath}"))
    {
        c.Open(); using var cmd = c.CreateCommand();
        cmd.CommandText = "INSERT INTO app_events (exe_name,start_time,end_time) VALUES ('legacy.exe',$start,$end)";
        cmd.Parameters.AddWithValue("$start", start.ToString("o"));
        cmd.Parameters.AddWithValue("$end", start.AddMinutes(30).ToString("yyyy-MM-dd HH:mm:ss"));
        cmd.ExecuteNonQuery();
    }
    DatabaseInitializer.Initialize(legacyPath);
    Check(Math.Abs(Scalar(legacyPath, "SELECT (julianday(end_time)-julianday(start_time))*86400 FROM app_events") - 1800) < .01, "Legacy timestamp format must not erase valid time");
    var api = new AnalyticsService(path);
    var first = await api.GetDashboardAsync(start.ToLocalTime().Date);
    var second = await api.GetDashboardAsync(start.ToLocalTime().Date.AddDays(1));
    Check(first.Summary.ActiveSeconds == 3600 && second.Summary.ActiveSeconds == 7200, "Midnight split must conserve all 3 hours");
    Check(first.TopApps.Single().Minutes == 60 && second.TopApps.Single().Minutes == 120, "Top apps must agree with summary");
    Check(first.Categories.Single().Minutes == 60 && second.Categories.Single().Minutes == 120, "Categories must agree with summary");
    Check(second.Heatmap.Last().Value == 120, "Heatmap must agree with summary");
    Check(second.Timeline.Any(x => x.StartHour == 0 && x.EndHour == 2), "Timeline must clip a session that started yesterday");

    var ledgerPath = Path.Combine(root, "exclusive-ledger.db");
    DatabaseInitializer.Initialize(ledgerPath);
    var ledgerDay = DateTime.SpecifyKind(DateTime.Now.Date.AddDays(-10), DateTimeKind.Local);
    var ledgerStart = ledgerDay.ToUniversalTime();
    using (var c = new SqliteConnection($"Data Source={ledgerPath}"))
    {
        c.Open();
        void AddApp(string exe, string category, double fromHours, double toHours)
        {
            using var cmd = c.CreateCommand();
            cmd.CommandText = "INSERT INTO app_events(exe_name,category,start_time,end_time,session_state) VALUES($exe,$cat,$start,$end,'active')";
            cmd.Parameters.AddWithValue("$exe", exe); cmd.Parameters.AddWithValue("$cat", category);
            cmd.Parameters.AddWithValue("$start", ledgerStart.AddHours(fromHours).ToString("o"));
            cmd.Parameters.AddWithValue("$end", ledgerStart.AddHours(toHours).ToString("o"));
            cmd.ExecuteNonQuery();
        }
        AddApp("Code.exe", "development", 0, 4); // stale row that was never closed
        AddApp("youtube.exe", "entertainment", 2, 2.5);
        AddApp("Code.exe", "development", 2.5, 3);
    }
    var ledger = await new AnalyticsService(ledgerPath).GetDashboardAsync(ledgerDay);
    Check(ledger.Summary.ActiveSeconds == 10800, "Exclusive foreground ledger must truncate stale overlaps");
    Check(Math.Abs(ledger.TopApps.Single(x => x.Name == "Code.exe").Minutes - 150) < .01 &&
          Math.Abs(ledger.TopApps.Single(x => x.Name == "youtube.exe").Minutes - 30) < .01,
        "Switching to a video and back must not charge the video interval to the prior app");
    Check(ledger.TopApps.Sum(x => x.Minutes) <= 24 * 60,
        "A day's primary app totals must never exceed the length of a day");

    var mediaClock = new FakeClock(ledgerStart.AddHours(5));
    TimeLens.Api.LiveStatusStore.Settings = TimeLens.Api.LiveStatusStore.Settings with { TrackAudio = true, TrackBrowser = true };
    var mediaTracker = new MediaTrackingService(ledgerPath, mediaClock);
    var media = new MediaStateDto("video-1", "https://youtube.com/watch?v=test", "Tutorial", "chrome", 7,
        "video", true, true, false, false, "background", "media-element", mediaClock.GetUtcNow());
    Check(mediaTracker.Observe(media), "Background web media state should be accepted");
    mediaClock.Now = mediaClock.Now.AddSeconds(15);
    Check(mediaTracker.Observe(media with { PictureInPicture = true, Visibility = "pip", ObservedAt = mediaClock.GetUtcNow() }),
        "PiP transition should be accepted");
    mediaClock.Now = mediaClock.Now.AddSeconds(15);
    mediaTracker.Observe(media with { PictureInPicture = true, Visibility = "pip", ObservedAt = mediaClock.GetUtcNow() });
    var mediaSummary = await new AnalyticsService(ledgerPath).GetDashboardAsync(ledgerDay);
    Check(mediaSummary.WebMedia.PlaybackSeconds == 30 && mediaSummary.WebMedia.BackgroundSeconds == 15 &&
          mediaSummary.WebMedia.PictureInPictureSeconds == 15,
        "Background and PiP playback durations must be measured without entering active-work totals");
    Check(mediaSummary.Summary.ActiveSeconds == ledger.Summary.ActiveSeconds,
        "Concurrent playback must never inflate primary active time");

    var throttledMediaPath = Path.Combine(root, "throttled-media.db");
    DatabaseInitializer.Initialize(throttledMediaPath);
    var throttledClock = new FakeClock(ledgerStart.AddHours(8));
    var throttledTracker = new MediaTrackingService(throttledMediaPath, throttledClock);
    var longVideo = media with { MediaId = "youtube-long", PictureInPicture = false,
        Visibility = "background", ObservedAt = throttledClock.GetUtcNow() };
    throttledTracker.Observe(longVideo);
    for (var minute = 1; minute <= 180; minute++)
    {
        throttledClock.Now = throttledClock.Now.AddMinutes(1);
        throttledTracker.Observe(longVideo with { ObservedAt = throttledClock.GetUtcNow() });
    }
    var longMediaSummary = await new AnalyticsService(throttledMediaPath).GetDashboardAsync(
        throttledClock.Now.ToLocalTime().Date);
    Check(Math.Abs(longMediaSummary.WebMedia.PlaybackSeconds - 10800) <= 1,
        "A three-hour background video must survive one-minute browser timer throttling");

    var suspendedMediaPath = Path.Combine(root, "suspended-media.db");
    DatabaseInitializer.Initialize(suspendedMediaPath);
    var suspendedClock = new FakeClock(ledgerStart.AddHours(12));
    var suspendedTracker = new MediaTrackingService(suspendedMediaPath, suspendedClock);
    var suspendedVideo = media with { MediaId = "youtube-suspended", PositionSeconds = 120,
        DurationSeconds = 14400, ObservedAt = suspendedClock.GetUtcNow() };
    suspendedTracker.Observe(suspendedVideo);
    suspendedClock.Now = suspendedClock.Now.AddMinutes(10);
    suspendedTracker.Tick();
    suspendedTracker.Observe(suspendedVideo with { PositionSeconds = 720, ObservedAt = suspendedClock.GetUtcNow() });
    var suspendedSummary = await new AnalyticsService(suspendedMediaPath).GetDashboardAsync(
        suspendedClock.Now.ToLocalTime().Date);
    Check(Math.Abs(suspendedSummary.WebMedia.PlaybackSeconds - 600) <= 1,
        "A suspended background page must recover playback proven by media-position progress");

    var seekMediaPath = Path.Combine(root, "seek-media.db");
    DatabaseInitializer.Initialize(seekMediaPath);
    var seekClock = new FakeClock(ledgerStart.AddHours(14));
    var seekTracker = new MediaTrackingService(seekMediaPath, seekClock);
    var seekVideo = media with { MediaId = "youtube-seek", PositionSeconds = 120,
        DurationSeconds = 14400, ObservedAt = seekClock.GetUtcNow() };
    seekTracker.Observe(seekVideo);
    seekClock.Now = seekClock.Now.AddMinutes(10);
    seekTracker.Observe(seekVideo with { PositionSeconds = 3720, ObservedAt = seekClock.GetUtcNow() });
    var seekSummary = await new AnalyticsService(seekMediaPath).GetDashboardAsync(seekClock.Now.ToLocalTime().Date);
    Check(seekSummary.WebMedia.PlaybackSeconds == 0,
        "A forward seek must not be mistaken for unattended playback");

    var checkpointMediaPath = Path.Combine(root, "checkpoint-media.db");
    DatabaseInitializer.Initialize(checkpointMediaPath);
    var checkpointClock = new FakeClock(ledgerStart.AddHours(16));
    var checkpointTracker = new MediaTrackingService(checkpointMediaPath, checkpointClock);
    var checkpointVideo = media with { MediaId = "youtube-checkpoints", PositionSeconds = 100,
        DurationSeconds = 14400, ObservedAt = checkpointClock.GetUtcNow() };
    checkpointTracker.Observe(checkpointVideo);
    checkpointClock.Now = checkpointClock.Now.AddSeconds(15);
    checkpointTracker.Observe(checkpointVideo with { PositionSeconds = 115, ObservedAt = checkpointClock.GetUtcNow() });
    checkpointClock.Now = checkpointClock.Now.AddSeconds(15);
    checkpointTracker.Observe(checkpointVideo with { PositionSeconds = 115, ObservedAt = checkpointClock.GetUtcNow() });
    checkpointClock.Now = checkpointClock.Now.AddSeconds(15);
    checkpointTracker.Observe(checkpointVideo with { PositionSeconds = 130, ObservedAt = checkpointClock.GetUtcNow() });
    checkpointClock.Now = checkpointClock.Now.AddSeconds(15);
    checkpointTracker.Observe(checkpointVideo with { PositionSeconds = 145, Playing = false, ObservedAt = checkpointClock.GetUtcNow() });
    var checkpointSummary = await new AnalyticsService(checkpointMediaPath).GetDashboardAsync(checkpointClock.Now.ToLocalTime().Date);
    Check(Math.Abs(checkpointSummary.WebMedia.PlaybackSeconds - 45) <= 1,
        "Media-position checkpoints must omit buffering while retaining proven playback and the final pause interval");

    long inputAge = 0;
    var idle = new IdleMonitor(() => inputAge);
    idle.SetSessionState("locked");
    Check(idle.GetState() == "away", "Locked is always away");
    idle.SetSessionState("sleep");
    idle.SetSessionState("wake");
    Check(idle.GetState() == "away", "Wake must not unlock the session");
    var transitions = new List<string>();
    idle.StateChanged += (_, to) => transitions.Add(to);
    idle.SetSessionState("unlocked");
    idle.IdleThresholdSeconds = int.MaxValue / 1000;
    Check(idle.GetState() == "active" && transitions.Contains("active"), "Unlock must emit a return transition to end idle");
    idle.IdleThresholdSeconds = 180;
    inputAge = 179999;
    Check(idle.GetState() == "active", "Reading within the idle timeout stays active");
    inputAge = 180000;
    Check(idle.GetState() == "idle", "Idle begins at the configured threshold");
    TimeLens.Api.LiveStatusStore.CurrentApp = "Twinmotion.exe";
    TimeLens.Api.LiveStatusStore.AudibleTab = "firefox";
    TimeLens.Api.LiveStatusStore.LastExtensionHeartbeat = DateTime.UtcNow;
    Check(idle.GetState() == "idle", "Background browser audio cannot keep Twinmotion active");
    TimeLens.Api.LiveStatusStore.CurrentApp = "firefox.exe";
    Check(idle.GetState() == "active", "Fresh foreground browser playback sustains activity");
    TimeLens.Api.LiveStatusStore.LastExtensionHeartbeat = DateTime.UtcNow.AddMinutes(-3);
    Check(idle.GetState() == "idle", "Stale browser audio cannot sustain activity");
    TimeLens.Api.LiveStatusStore.LastExtensionHeartbeat = DateTime.UtcNow;
    inputAge = 7200000;
    Check(idle.GetState() == "idle", "Unattended playback is bounded");
    inputAge = 0;
    Check(idle.GetState() == "active", "New input resumes activity");

    // Preserve all applications and seconds, including short shell interactions.
    var shortPath = Path.Combine(root, "short.db");
    DatabaseInitializer.Initialize(shortPath);
    clock.Now = start;
    using (var writer = new EventWriter(shortPath, clock))
    {
        for (var i = 0; i < 12; i++)
        {
            writer.OpenAppEvent($"app{i}.exe", $"title{i}", i + 1, "active", i == 0 ? "system" : "work");
            clock.Now = clock.Now.AddSeconds(2);
        }
    }
    var shortData = await new AnalyticsService(shortPath).GetDashboardAsync(start.ToLocalTime().Date);
    Check(shortData.TopApps.Length == 12, "Apps page must not be limited to eight apps");
    Check(shortData.Summary.ActiveSeconds == 24 && shortData.Timeline.Length == 12, "Short switches and foreground shell time must survive");
    Check(Math.Abs(shortData.TopApps.Sum(x => x.Minutes) * 60 - 24) < .001, "Per-app minutes must retain seconds");
    Check(Math.Abs(shortData.Heatmap.Last().Value * 60 - 24) < .001, "Heatmap must preserve activity shorter than a minute");
    var deletePath = Path.Combine(root, "privacy-delete.db");
    DatabaseInitializer.Initialize(deletePath);
    using (var deleteWriter = new EventWriter(deletePath, clock))
    {
        deleteWriter.OpenAppEvent("private.exe", "Private", 99, "active", "other");
        deleteWriter.InsertInputActivity(3, 2, 99, "private.exe", clock.Now);
        deleteWriter.InsertBlockLog("private.exe", "hide");
        deleteWriter.ClearAllActivity();
        Check(Scalar(deletePath, "SELECT (SELECT count(*) FROM app_events) + (SELECT count(*) FROM input_activity) + (SELECT count(*) FROM block_log)") == 0,
            "Privacy deletion must drain queued writes and remove every activity class");
    }
    var retentionPath = Path.Combine(root, "retention-boundary.db");
    DatabaseInitializer.Initialize(retentionPath);
    var retentionCutoff = DateTime.UtcNow.AddDays(-30);
    using (var retentionConn = new SqliteConnection($"Data Source={retentionPath}"))
    {
        retentionConn.Open();
        using var retentionInsert = retentionConn.CreateCommand();
        retentionInsert.CommandText = """
            INSERT INTO app_events(exe_name,start_time,end_time) VALUES('boundary.exe',$start,$end);
            INSERT INTO block_log(blocked_exe,blocked_action,timestamp) VALUES('old.exe','hide',$old);
            """;
        retentionInsert.Parameters.AddWithValue("$start", retentionCutoff.AddHours(-1).ToString("o"));
        retentionInsert.Parameters.AddWithValue("$end", retentionCutoff.AddHours(1).ToString("o"));
        retentionInsert.Parameters.AddWithValue("$old", retentionCutoff.AddSeconds(-1).ToString("o"));
        retentionInsert.ExecuteNonQuery();
    }
    DataRetentionService.Purge(retentionPath, 30);
    var retainedSeconds = Scalar(retentionPath, "SELECT (julianday(end_time)-julianday(start_time))*86400 FROM app_events WHERE exe_name='boundary.exe'");
    Check(retainedSeconds is > 3500 and < 3700 && Scalar(retentionPath, "SELECT count(*) FROM block_log") == 0,
        "Retention must clip boundary-spanning intervals and purge discrete privacy records");
    using (var capture = new InputMonitor())
    using (var inputWriter = new EventWriter(shortPath, clock))
    {
        capture.InputActivityTick += (keys, clicks, pid, exe, observedAt) => inputWriter.InsertInputActivity(keys, clicks, pid, exe, observedAt);
        var midnight = start.ToLocalTime().Date.AddDays(1).ToUniversalTime();
        capture.RecordInput(1, "midnight.exe", 2, 1, midnight.AddSeconds(-1));
        capture.RecordInput(1, "midnight.exe", 3, 2, midnight.AddSeconds(1));
        capture.Flush();
    }
    Check(Scalar(shortPath, "SELECT COUNT(*) FROM input_activity WHERE exe_name='midnight.exe'") == 2, "Input batches must not merge across midnight");
    var inputBeforeMidnight = await new AnalyticsService(shortPath).GetDashboardAsync(start.ToLocalTime().Date);
    Check(inputBeforeMidnight.Summary.TotalKeystrokes == 2, "Delayed flush must retain the input capture day");
    using (var input = new InputMonitor())
    {
        var counts = new Dictionary<string, int>();
        input.InputActivityTick += (keys, clicks, pid, exe, observedAt) => counts[exe!] = keys;
        input.RecordInput(1, "editor.exe", 10, 0);
        input.RecordInput(2, "browser.exe", 3, 1);
        input.Flush();
        Check(counts["editor.exe"] == 10 && counts["browser.exe"] == 3, "Input belongs to the app at capture time");
    }
    var browserPath = Path.Combine(root, "browser.db");
    DatabaseInitializer.Initialize(browserPath);
    clock.Now = start;
    TimeLens.Api.LiveStatusStore.CurrentApp = "firefox.exe";
    TimeLens.Api.LiveStatusStore.SystemState = "active";
    TimeLens.Api.LiveStatusStore.IsIdle = false;
    var tracker = new BrowserTrackingService(browserPath, clock);
    var tabA = new TimeLens.Api.Dtos.BrowserEventDto("wrong.example", "https://example.com/a", "A", "firefox", false, 1);
    var quietPath = Path.Combine(root, "quiet-browser.db");
    DatabaseInitializer.Initialize(quietPath);
    var quietTracker = new BrowserTrackingService(quietPath, clock);
    quietTracker.Observe(tabA);
    clock.Now = start.AddSeconds(1);
    quietTracker.Observe(tabA);
    Check(Scalar(quietPath, "SELECT (julianday(end_time)-julianday(start_time))*86400 FROM browser_events") == 0,
        "Duplicate browser notifications should refresh the lease without a database write");
    clock.Now = start.AddSeconds(10);
    quietTracker.Tick();
    Check(Math.Abs(Scalar(quietPath, "SELECT (julianday(end_time)-julianday(start_time))*86400 FROM browser_events") - 10) < .01,
        "Coalescing notifications must preserve the next durable activity checkpoint");
    clock.Now = start;
    for (var i = 0; i <= 3600; i++)
    {
        clock.Now = start.AddSeconds(i);
        if (i % 5 == 0) tracker.Observe(tabA);
        tracker.Tick();
    }
    tracker.Observe(tabA with { Title = "Updated page title" });
    Check(Scalar(browserPath, "SELECT COUNT(*) FROM browser_events") == 1, "Heartbeats and title refreshes must not inflate visits");
    Check(Math.Abs(Scalar(browserPath, "SELECT (julianday(end_time)-julianday(start_time))*86400 FROM browser_events") - 3600) < .01, "Long website visits must remain durable without a two-minute cap");
    clock.Now = clock.Now.AddSeconds(1);
    tracker.Observe(tabA with { TabId = 2, Url = "https://second.example/", Title = "B" });
    clock.Now = clock.Now.AddSeconds(2);
    tracker.Leave("firefox", 1); // Closing a background tab must not close B.
    tracker.Tick();
    TimeLens.Api.LiveStatusStore.CurrentApp = "editor.exe";
    clock.Now = clock.Now.AddSeconds(1);
    tracker.Tick();
    var duration = Scalar(browserPath, "SELECT SUM((julianday(end_time)-julianday(start_time))*86400) FROM browser_events");
    Check(Math.Abs(duration - 3604) < .01, "Tab switches must partition, not overlap, website time");
    clock.Now = clock.Now.AddMinutes(10);
    tracker.Tick();
    tracker.Observe(tabA);
    Check(Scalar(browserPath, "SELECT COUNT(*) FROM browser_events") == 2, "Background browser must not create activity");
    TimeLens.Api.LiveStatusStore.CurrentApp = "firefox.exe";
    tracker.Observe(tabA with { ObservedAt = new DateTimeOffset(start) });
    Check(Scalar(browserPath, "SELECT COUNT(*) FROM browser_events") == 2, "Stale delivery cannot become current activity");
    TimeLens.Api.LiveStatusStore.IsIdle = true;
    tracker.Observe(tabA);
    Check(Scalar(browserPath, "SELECT COUNT(*) FROM browser_events") == 2, "Idle browser cannot open activity");
    TimeLens.Api.LiveStatusStore.IsIdle = false;
    tracker.Observe(tabA);
    clock.Now = clock.Now.AddHours(2);
    tracker.Tick();
    DatabaseInitializer.Initialize(browserPath);
    Check(Math.Abs(Scalar(browserPath, "SELECT SUM((julianday(end_time)-julianday(start_time))*86400) FROM browser_events") - duration) < .01, "Suspend and restart cannot invent browser time");
    Check(!BrowserTrackingService.MatchesForeground("chrome", "msedge.exe"), "Chrome cannot claim Edge activity");


    // Website durations must be corroborated by foreground desktop intervals.
    using (var conn = new SqliteConnection($"Data Source={browserPath}"))
    {
        conn.Open(); using var cmd = conn.CreateCommand();
        cmd.CommandText = "INSERT INTO app_events(exe_name,start_time,end_time,category) VALUES('firefox.exe',$start,$end,'browsing')";
        cmd.Parameters.AddWithValue("$start", start.ToString("o"));
        cmd.Parameters.AddWithValue("$end", start.AddSeconds(3604).ToString("o"));
        cmd.ExecuteNonQuery();
    }
    var accuracyPath = Path.Combine(root, "accuracy.db");
    DatabaseInitializer.Initialize(accuracyPath);
    using (var conn = new SqliteConnection($"Data Source={accuracyPath}"))
    {
        conn.Open();
        void Insert(string sql, int from, int to)
        {
            using var cmd = conn.CreateCommand(); cmd.CommandText = sql;
            cmd.Parameters.AddWithValue("$start", start.AddSeconds(from).ToString("o"));
            cmd.Parameters.AddWithValue("$end", start.AddSeconds(to).ToString("o")); cmd.ExecuteNonQuery();
        }
        Insert("INSERT INTO app_events(exe_name,start_time,end_time) VALUES('chrome.exe',$start,$end)", 0, 60);
        Insert("INSERT INTO app_events(exe_name,start_time,end_time) VALUES('editor.exe',$start,$end)", 60, 100);
        Insert("INSERT INTO browser_events(domain,url,title,browser,start_time,end_time) VALUES('a.example','https://a.example/','A','chrome',$start,$end)", 0, 80);
        Insert("INSERT INTO browser_events(domain,url,title,browser,start_time,end_time) VALUES('b.example','https://b.example/','B','chrome',$start,$end)", 50, 100);
        Insert("INSERT INTO idle_spans(start_time,end_time) VALUES($start,$end)", 20, 30);
        Insert("INSERT INTO idle_spans(start_time,end_time) VALUES($start,$end)", 25, 35);
        var corrected = await BrowserAnalyticsService.ReadAsync(conn, start, start.AddSeconds(100));
        Check(corrected.Single(x => x.Domain == "a.example").TotalSeconds == 35 && corrected.Single(x => x.Domain == "b.example").TotalSeconds == 10,
            "Legacy overlapping tabs, overlapping idle spans and background app intervals must not inflate website time");
        Check(corrected.All(x => x.Keystrokes is null && x.Clicks is null), "Missing historical website input must remain unknown");
    }
    var staleBrowserPath = Path.Combine(root, "stale-browser.db");
    DatabaseInitializer.Initialize(staleBrowserPath);
    using (var conn = new SqliteConnection($"Data Source={staleBrowserPath}"))
    {
        conn.Open();
        void Insert(string sql, int from, int to)
        {
            using var cmd = conn.CreateCommand(); cmd.CommandText = sql;
            cmd.Parameters.AddWithValue("$start", start.AddSeconds(from).ToString("o"));
            cmd.Parameters.AddWithValue("$end", start.AddSeconds(to).ToString("o")); cmd.ExecuteNonQuery();
        }
        Insert("INSERT INTO app_events(exe_name,start_time,end_time) VALUES('chrome.exe',$start,$end)", 0, 100);
        Insert("INSERT INTO app_events(exe_name,start_time,end_time) VALUES('Code.exe',$start,$end)", 40, 80);
        Insert("INSERT INTO browser_events(domain,url,title,browser,start_time,end_time) VALUES('youtube.com','https://youtube.com/watch?v=test','Tutorial','chrome',$start,$end)", 0, 100);
        var corrected = await BrowserAnalyticsService.ReadAsync(conn, start, start.AddSeconds(100));
        var visits = await BrowserAnalyticsService.ReadVisitsAsync(conn, start, start.AddSeconds(100));
        Check(corrected.Single().TotalSeconds == 40 && visits.Single().ActiveSeconds == 40 &&
              corrected.Single().LastVisit == start.AddSeconds(40).ToString("o"),
            "A stale browser window row must stop when a newer non-browser foreground observation supersedes it");
    }
    clock.Now = start.AddSeconds(55);
    var inputTracker = new BrowserTrackingService(accuracyPath, clock);
    var inputBatch = new TimeLens.Api.Dtos.BrowserInputDto(Guid.NewGuid().ToString(), "https://b.example/", "B", "firefox", new DateTimeOffset(clock.Now), 7, 3);
    Check(inputTracker.RecordInput(inputBatch) && inputTracker.RecordInput(inputBatch), "Input delivery retries must be accepted idempotently");
    Check(Scalar(accuracyPath, "SELECT SUM(keystrokes) FROM browser_input_batches") == 7, "A retry must not double input counts");
    var preservedBatch = inputBatch with { BatchId = Guid.NewGuid().ToString(), ObservedAt = new DateTimeOffset(clock.Now.AddDays(-500)), Keystrokes = 4, Clicks = 2 };
    Check(inputTracker.RecordInput(preservedBatch), "Input queued before a disable or extension update must remain recordable within retention");
    var expiredBatch = preservedBatch with { BatchId = Guid.NewGuid().ToString(), ObservedAt = new DateTimeOffset(clock.Now.AddDays(-TimeLens.Api.LiveStatusStore.Settings.RetentionDays - 1)) };
    Check(!inputTracker.RecordInput(expiredBatch), "Pending extension input older than retention must not be restored");
    TimeLens.Api.LiveStatusStore.Settings = TimeLens.Api.LiveStatusStore.Settings with { TrackInput = false };
    Check(!inputTracker.RecordInput(inputBatch with { BatchId = Guid.NewGuid().ToString() }), "Disabled input must not be stored");
    TimeLens.Api.LiveStatusStore.Settings = TimeLens.Api.LiveStatusStore.Settings with { TrackInput = true };
    using (var conn = new SqliteConnection($"Data Source={accuracyPath}"))
    {
        conn.Open();
        var detail = await BrowserAnalyticsService.ReadAsync(conn, start, start.AddSeconds(100));
        Check(detail.Single(x => x.Domain == "b.example").Pages!.Single(x => x.Browser == "firefox").Keystrokes == 7, "Website page details must expose recorded input");
        TimeLens.Api.LiveStatusStore.Settings = TimeLens.Api.LiveStatusStore.Settings with { BrowserUrlMode = "domain", BrowserStoreTitles = false };
        var privateBatch = inputBatch with { BatchId = Guid.NewGuid().ToString(), Url = "https://private.example/account?secret=value", Title = "Private title" };
        Check(inputTracker.RecordInput(privateBatch), "Privacy-filtered Firefox input remains trackable");
        using var privacyCmd = conn.CreateCommand();
        privacyCmd.CommandText = "SELECT url || '|' || title FROM browser_input_batches WHERE domain='private.example'";
        Check((privacyCmd.ExecuteScalar()?.ToString()) == "https://private.example/|", "URL detail and titles must be removed before database storage");
        TimeLens.Api.LiveStatusStore.Settings = TimeLens.Api.LiveStatusStore.Settings with { BrowserUrlMode = "full", BrowserStoreTitles = true };
    }
    Console.WriteLine("PASS: corroborated website time, legacy overlap repair at query time, idle union, input deduplication and missing-data semantics.");
    var chromePath = Path.Combine(root, "chrome.db");
    DatabaseInitializer.Initialize(chromePath);
    clock.Now = start;
    TimeLens.Api.LiveStatusStore.CurrentApp = "chrome.exe";
    var chromeTracker = new BrowserTrackingService(chromePath, clock);
    chromeTracker.Observe(new TimeLens.Api.Dtos.BrowserEventDto("example.com", "https://example.com/", "Chrome", "chrome", false, 1));
    clock.Now = start.AddSeconds(3);
    chromeTracker.Tick();
    Check(Scalar(chromePath, "SELECT count(*) FROM browser_events") == 1, "Chrome observations must be accepted after pairing support is restored");
    Check(chromeTracker.RecordInput(new TimeLens.Api.Dtos.BrowserInputDto(Guid.NewGuid().ToString(), "https://example.com/", "Chrome", "chrome", new DateTimeOffset(clock.Now), 2, 1)), "Chrome input must be accepted");
    TimeLens.Api.LiveStatusStore.CurrentApp = "firefox.exe";
    // Run real HTTP routes on a free loopback port, without touching an installed tracker.
    var listener = new System.Net.Sockets.TcpListener(System.Net.IPAddress.Loopback, 0);
    listener.Start();
    var port = ((System.Net.IPEndPoint)listener.LocalEndpoint).Port;
    listener.Stop();
    using var stopApi = new CancellationTokenSource();
    var host = TimeLens.Api.ApiHost.StartAsync(browserPath, stopApi.Token, port: port, requireAuthentication: false);
    using var client = new HttpClient { BaseAddress = new Uri($"http://127.0.0.1:{port}"), Timeout = TimeSpan.FromSeconds(5) };
    try
    {
        for (var i = 0; ; i++)
        {
            try { (await client.GetAsync("/api/settings")).EnsureSuccessStatusCode(); break; }
            catch when (i < 30) { await Task.Delay(100); }
        }
        async Task<int> SiteSeconds(DateTime date)
        {
            using var json = System.Text.Json.JsonDocument.Parse(await client.GetStringAsync($"/api/browser-time-summary?date={date:yyyy-MM-dd}"));
            return json.RootElement.EnumerateArray().Sum(x => x.GetProperty("totalSeconds").GetInt32());
        }
        Check(await SiteSeconds(start.ToLocalTime().Date) == 3600, "HTTP site summary must not cap a durable one-hour visit");
        Check(await SiteSeconds(start.ToLocalTime().Date.AddDays(1)) == 4, "HTTP site summary must split visits at local midnight");
        using (var hourly = System.Text.Json.JsonDocument.Parse(await client.GetStringAsync($"/api/browser-hourly?date={start.ToLocalTime():yyyy-MM-dd}")))
            Check(Math.Abs(hourly.RootElement.EnumerateArray().Sum(x => x.GetProperty("totalSeconds").GetDouble()) - 3600) < .01,
                "Hourly website time must match corroborated daily time");
        var batchJson = System.Text.Json.JsonSerializer.Serialize(new {
            batchId = Guid.NewGuid().ToString(), url = "https://example.com/", title = "Input test", browser = "firefox",
            observedAt = DateTimeOffset.UtcNow, keystrokes = 4, clicks = 2 });
        for (var attempt = 0; attempt < 2; attempt++)
        {
            using var inputBody = new StringContent(batchJson, System.Text.Encoding.UTF8, "application/json");
            using var response = await client.PostAsync("/api/browser-input", inputBody);
            response.EnsureSuccessStatusCode();
            Check((await response.Content.ReadAsStringAsync()).Contains("true"), "HTTP input accepts a valid batch");
        }
        Check(Scalar(browserPath, "SELECT SUM(keystrokes) FROM browser_input_batches") == 4, "HTTP retries must not double input");
        using var observation = new StringContent("{\"domain\":\"example.com\",\"url\":\"https://example.com/\",\"title\":\"live\",\"browser\":\"firefox\",\"audible\":false,\"tabId\":20}", System.Text.Encoding.UTF8, "application/json");
        (await client.PostAsync("/api/browser-event", observation)).EnsureSuccessStatusCode();
        await Task.Delay(100);
        using var pulse = new StringContent("{\"domain\":\"example.com\",\"url\":\"https://example.com/\",\"title\":\"live\",\"browser\":\"firefox\",\"tabId\":20}", System.Text.Encoding.UTF8, "application/json");
        (await client.PostAsync("/api/browser-heartbeat", pulse)).EnsureSuccessStatusCode();
        using var leave = new StringContent("{\"browser\":\"firefox\",\"tabId\":20}", System.Text.Encoding.UTF8, "application/json");
        (await client.PostAsync("/api/browser-leave", leave)).EnsureSuccessStatusCode();
        Check(Scalar(browserPath, "SELECT COUNT(*) FROM browser_events WHERE tab_id=20") == 1, "HTTP heartbeat shares the event writer and does not inflate visits");
        using (var visitResponse = await client.GetAsync($"/api/browser-visits?date={start.ToLocalTime():yyyy-MM-dd}"))
        {
            visitResponse.EnsureSuccessStatusCode();
            using var visitJson = System.Text.Json.JsonDocument.Parse(await visitResponse.Content.ReadAsStringAsync());
            Check(visitJson.RootElement.ValueKind == System.Text.Json.JsonValueKind.Array,
                "Browser visit details must return a stable array payload.");
        }
        using (var exportResponse = await client.GetAsync($"/api/export?format=json&range=custom&start={start.ToLocalTime():yyyy-MM-dd}&end={start.ToLocalTime().AddDays(1):yyyy-MM-dd}"))
        {
            exportResponse.EnsureSuccessStatusCode();
            Check(exportResponse.Content.Headers.ContentDisposition?.FileName?.Contains("-to-") == true,
                "Custom exports must identify their inclusive date range.");
        }
        Check((await client.GetAsync("/api/export?format=csv&range=custom&start=2026-02-02&end=2026-01-01")).StatusCode == System.Net.HttpStatusCode.BadRequest,
            "Reverse custom export ranges must be rejected.");
        foreach (var rangeUrl in new[] { "/api/export?format=csv&range=month&month=2026-02", "/api/export?format=json&range=year&year=2025" })
            (await client.GetAsync(rangeUrl)).EnsureSuccessStatusCode();
        // The test host has no shutdown callback: exercise real exit responses safely.
        var originalSettings = TimeLens.Api.LiveStatusStore.Settings;
        using var passwordBody = new StringContent("{\"password\":\"exit-policy-test\"}", System.Text.Encoding.UTF8, "application/json");
        (await client.PostAsync("/api/block/protection/setup", passwordBody)).EnsureSuccessStatusCode();
        var protectedSettings = TimeLens.Api.LiveStatusStore.Settings with { BlockExitProtection = true };
        try
        {
            foreach (var blocklist in new[] { "[]", "[\"game.exe\"]", "[\"example.com\"]",
                TimeLens.Api.BlockEntryHelper.Serialize([new("example.com", "t", DateTime.UtcNow.AddHours(-1).ToString("o"))]), "[]" })
            {
                TimeLens.Api.LiveStatusStore.Settings = protectedSettings with { FocusBlocklist = blocklist };
                using var exitResponse = await client.PostAsync("/api/app/exit", null);
                var expected = blocklist.Contains("game.exe") || blocklist == "[\"example.com\"]" ? 423 : 200;
                Check((int)exitResponse.StatusCode == expected, "HTTP exit must protect existing targets and immediately allow empty or expired lists.");
            }
        }
        finally { TimeLens.Api.LiveStatusStore.Settings = originalSettings; }
    }
    finally { stopApi.Cancel(); await host; }
    Console.WriteLine("PASS: isolated HTTP browser ingestion, heartbeat, leave, long-visit totals and midnight boundaries.");

    listener = new System.Net.Sockets.TcpListener(System.Net.IPAddress.Loopback, 0);
    listener.Start();
    port = ((System.Net.IPEndPoint)listener.LocalEndpoint).Port;
    listener.Stop();
    using var stopSecureApi = new CancellationTokenSource();
    var secureHost = TimeLens.Api.ApiHost.StartAsync(browserPath, stopSecureApi.Token,
        saveSetting: (key, value) => new SettingsService(browserPath).Save(key, value), port: port);
    using var anonymous = new HttpClient { BaseAddress = new Uri($"http://127.0.0.1:{port}"), Timeout = TimeSpan.FromSeconds(5) };
    using var dashboardHandler = new HttpClientHandler { CookieContainer = new System.Net.CookieContainer() };
    using var dashboard = new HttpClient(dashboardHandler) { BaseAddress = anonymous.BaseAddress, Timeout = TimeSpan.FromSeconds(5) };
    try
    {
        for (var i = 0; ; i++)
        {
            try { await dashboard.GetAsync("/"); break; }
            catch when (i < 30) { await Task.Delay(100); }
        }
        Check((await anonymous.GetAsync("/api/settings")).StatusCode == System.Net.HttpStatusCode.Unauthorized,
            "Unauthenticated localhost callers must not read settings");
        using (var renewedSession = await dashboard.GetAsync("/api/settings"))
        {
            renewedSession.EnsureSuccessStatusCode();
            Check(renewedSession.Headers.TryGetValues("Set-Cookie", out var cookies) &&
                  cookies.Any(cookie => cookie.StartsWith("TimeLens-Session=", StringComparison.Ordinal) &&
                                       cookie.Contains("max-age=43200", StringComparison.OrdinalIgnoreCase) &&
                                       cookie.Contains("httponly", StringComparison.OrdinalIgnoreCase)),
                "Authenticated API requests must renew the protected dashboard session");
        }
        using (var protectedSetting = new StringContent("{\"block_password_hash\":\"attacker\"}", System.Text.Encoding.UTF8, "application/json"))
            Check((await dashboard.PostAsync("/api/settings", protectedSetting)).StatusCode == System.Net.HttpStatusCode.BadRequest,
                "Protected settings must not be writable through the public settings route");
        using (var invalidRetention = new StringContent("{\"retentionDays\":-1}", System.Text.Encoding.UTF8, "application/json"))
            Check((await dashboard.PostAsync("/api/settings", invalidRetention)).StatusCode == System.Net.HttpStatusCode.BadRequest,
                "Invalid retention must be rejected before it can delete history");
        using (var longestRetention = new StringContent("{\"retentionDays\":730}", System.Text.Encoding.UTF8, "application/json"))
            (await dashboard.PostAsync("/api/settings", longestRetention)).EnsureSuccessStatusCode();
        Check(Scalar(browserPath, "SELECT count(*) FROM settings WHERE key='retention_days' AND value='730'") == 1,
            "Every retention period offered by Settings must be accepted and persisted");
        using (var invalidBatch = new StringContent("{\"theme\":\"terminal\",\"retentionDays\":-1}", System.Text.Encoding.UTF8, "application/json"))
            Check((await dashboard.PostAsync("/api/settings", invalidBatch)).StatusCode == System.Net.HttpStatusCode.BadRequest,
                "A rejected settings batch must not partially apply earlier values");
        Check(Scalar(browserPath, "SELECT count(*) FROM settings WHERE key='theme' AND value='default'") == 1,
            "Rejected settings batches must not persist partial changes");
        using (var invalidTrailingSetting = new StringContent("{\"showTitles\":false,\"theme\":\"invalid\"}", System.Text.Encoding.UTF8, "application/json"))
            Check((await dashboard.PostAsync("/api/settings", invalidTrailingSetting)).StatusCode == System.Net.HttpStatusCode.BadRequest,
                "All settings must be validated before any value in a batch is persisted");
        Check(Scalar(browserPath, "SELECT count(*) FROM settings WHERE key='show_titles'") == 0,
            "A later invalid setting must not partially persist an earlier setting");
        using (var secondsPreference = new StringContent("{\"showSeconds\":true}", System.Text.Encoding.UTF8, "application/json"))
            (await dashboard.PostAsync("/api/settings", secondsPreference)).EnsureSuccessStatusCode();
        Check(Scalar(browserPath, "SELECT count(*) FROM settings WHERE key='show_seconds' AND value='true'") == 1 &&
              TimeLens.Api.LiveStatusStore.Settings.ShowSeconds,
            "Duration precision preference was not saved and applied live");
        using (var paperTheme = new StringContent("{\"theme\":\"paper\"}", System.Text.Encoding.UTF8, "application/json"))
            (await dashboard.PostAsync("/api/settings", paperTheme)).EnsureSuccessStatusCode();
        Check(TimeLens.Api.LiveStatusStore.Settings.Theme == "paper", "Paper theme must be accepted and applied live");
        using var codeResponse = await dashboard.PostAsync("/api/pair/code", null);
        codeResponse.EnsureSuccessStatusCode();
        using var codeDoc = System.Text.Json.JsonDocument.Parse(await codeResponse.Content.ReadAsStringAsync());
        var code = codeDoc.RootElement.GetProperty("code").GetString();
        using var exchange = new HttpRequestMessage(HttpMethod.Post, "/api/pair/exchange")
        {
            Content = new StringContent(System.Text.Json.JsonSerializer.Serialize(new { code }), System.Text.Encoding.UTF8, "application/json")
        };
        exchange.Headers.Add("Origin", "moz-extension://timelens-test");
        using var exchangeResponse = await anonymous.SendAsync(exchange);
        exchangeResponse.EnsureSuccessStatusCode();
        using var tokenDoc = System.Text.Json.JsonDocument.Parse(await exchangeResponse.Content.ReadAsStringAsync());
        var token = tokenDoc.RootElement.GetProperty("token").GetString();
        using var extensionSettings = new HttpRequestMessage(HttpMethod.Get, "/api/extension/settings");
        extensionSettings.Headers.Add("Origin", "moz-extension://timelens-test");
        extensionSettings.Headers.Add("X-TimeLens-Extension", token);
        (await anonymous.SendAsync(extensionSettings)).EnsureSuccessStatusCode();
        using var extensionAdmin = new HttpRequestMessage(HttpMethod.Post, "/api/settings")
        {
            Content = new StringContent("{\"trackBrowser\":false}", System.Text.Encoding.UTF8, "application/json")
        };
        extensionAdmin.Headers.Add("Origin", "moz-extension://timelens-test");
        extensionAdmin.Headers.Add("X-TimeLens-Extension", token);
        Check((await anonymous.SendAsync(extensionAdmin)).StatusCode == System.Net.HttpStatusCode.Unauthorized,
            "Firefox pairing must not grant dashboard administration rights");
        using var securityConn = new SqliteConnection($"Data Source={browserPath}");
        securityConn.Open();
        using var securityCmd = securityConn.CreateCommand();
        securityCmd.CommandText = "SELECT value FROM settings WHERE key='firefox_pair_token_hash'";
        var storedToken = securityCmd.ExecuteScalar()?.ToString();
        Check(storedToken?.Length == 64 && storedToken != token,
            "The Firefox bearer token must never be stored in plaintext");
        using (var statusDoc = System.Text.Json.JsonDocument.Parse(await dashboard.GetStringAsync("/api/extension-status")))
            Check(statusDoc.RootElement.GetProperty("paired").GetBoolean(),
                "Extension status must preserve the paired state even without a current heartbeat");
        using var nextCodeResponse = await dashboard.PostAsync("/api/pair/code", null);
        using var nextCodeDoc = System.Text.Json.JsonDocument.Parse(await nextCodeResponse.Content.ReadAsStringAsync());
        using var chromeExchange = new HttpRequestMessage(HttpMethod.Post, "/api/pair/exchange") {
            Content = new StringContent(System.Text.Json.JsonSerializer.Serialize(new { code = nextCodeDoc.RootElement.GetProperty("code").GetString() }), System.Text.Encoding.UTF8, "application/json") };
        chromeExchange.Headers.Add("Origin", "chrome-extension://test-profile");
        using var chromeResponse = await anonymous.SendAsync(chromeExchange);
        chromeResponse.EnsureSuccessStatusCode();
        using var chromeDoc = System.Text.Json.JsonDocument.Parse(await chromeResponse.Content.ReadAsStringAsync());
        foreach (var pairedToken in new[] { token, chromeDoc.RootElement.GetProperty("token").GetString() })
        {
            using var pairedRequest = new HttpRequestMessage(HttpMethod.Get, "/api/extension/settings");
            pairedRequest.Headers.Add("X-TimeLens-Extension", pairedToken);
            (await anonymous.SendAsync(pairedRequest)).EnsureSuccessStatusCode();
        }
        using var revoke = await dashboard.PostAsync("/api/pair/revoke", null);
        revoke.EnsureSuccessStatusCode();
        using (var revokedStatus = System.Text.Json.JsonDocument.Parse(await dashboard.GetStringAsync("/api/extension-status")))
            Check(!revokedStatus.RootElement.GetProperty("paired").GetBoolean() && !revokedStatus.RootElement.GetProperty("connected").GetBoolean(),
                "Revoking browsers must clear the durable paired state");
        using var revokedRequest = new HttpRequestMessage(HttpMethod.Get, "/api/extension/settings");
        revokedRequest.Headers.Add("X-TimeLens-Extension", token);
        Check((await anonymous.SendAsync(revokedRequest)).StatusCode == System.Net.HttpStatusCode.Unauthorized, "Revocation must invalidate paired browser tokens");

        var settingsService = new SettingsService(browserPath);
        settingsService.Save("release_notice_pending", "true");
        settingsService.Save("release_notice_version", "8.1.0");
        using (var notice = System.Text.Json.JsonDocument.Parse(await dashboard.GetStringAsync("/api/release-notice")))
            Check(notice.RootElement.GetProperty("pending").GetBoolean() && notice.RootElement.GetProperty("version").GetString() == "8.1.0",
                "Release notice must survive dashboard sessions until acknowledged");
        (await dashboard.PostAsync("/api/release-notice/dismiss", null)).EnsureSuccessStatusCode();
        Check(Scalar(browserPath, "SELECT count(*) FROM settings WHERE key='release_notice_pending' AND value='false'") == 1,
            "Release notice acknowledgement must persist");

    }
    finally { stopSecureApi.Cancel(); await secureHost; }
    Console.WriteLine("PASS: localhost API session isolation and one-time Firefox pairing.");
    Console.WriteLine("PASS: 12 short apps, precise totals, input attribution, one-hour browser visit, tab partition, focus, idle, stale requests, suspend and restart.");
    Console.WriteLine("PASS: durable 3-hour session, restart, observation gap, midnight summary/apps/categories/heatmap/timeline, lock/sleep/wake/unlock.");
}
finally { SqliteConnection.ClearAllPools(); Directory.Delete(root, true); }

static double Scalar(string path, string sql)
{
    using var c = new SqliteConnection($"Data Source={path}"); c.Open();
    using var cmd = c.CreateCommand(); cmd.CommandText = sql; return Convert.ToDouble(cmd.ExecuteScalar());
}
static void Check(bool condition, string message) { if (!condition) throw new Exception(message); }
}
}

sealed class FakeClock(DateTime now) : TimeProvider
{
    public DateTime Now = now;
    public override DateTimeOffset GetUtcNow() => new(Now);
}
