using System.Collections.Concurrent;
using System.Drawing;
using System.Drawing.Imaging;
using System.Globalization;
using System.Linq;
using System.Reflection;
using System.Runtime.InteropServices;
using System.Runtime.Versioning;
using System.Text.RegularExpressions;
using System.Text.Json.Serialization;
using TimeLens.Api.Dtos;
using TimeLens.Api.Services;
using static TimeLens.Api.BlockMediaStore;

namespace TimeLens.Api;

public static class ApiHost
{
    [DllImport("user32.dll")]
    [return: MarshalAs(UnmanagedType.Bool)]
    private static extern bool IsWindowVisible(IntPtr hWnd);

    public const int DefaultPort = 47821;
    private const int MaxBlockImageBytes = 4 * 1024 * 1024;
    private const int MaxBlockVideoBytes = 8 * 1024 * 1024;
    private static BrowserTrackingService? _browserTracker;
    private static MediaTrackingService? _mediaTracker;
    private static long _lastExtensionStatusPersistTicks;
    public static void UpdateBrowserTracking()
    {
        _browserTracker?.Tick();
        _mediaTracker?.Tick();
    }
    private static readonly ConcurrentDictionary<string, byte[]> IconCache = new(StringComparer.OrdinalIgnoreCase);
    private static readonly HashSet<string> PublicSettingNames = new(StringComparer.Ordinal)
    {
        "offlineWorkEnabled", "trackAudio", "trackBrowser", "trackInput", "idleThresholdSeconds", "theme",
        "browserUrlMode", "browserStoreTitles",
        "timelineGrouped", "autoStart", "retentionDays", "showTitles", "breakReminder",
        "breakIntervalMinutes", "focusMode", "focusBlocklist", "blockAction", "blockTitle",
        "blockMessage", "blockNotifyIntervalSeconds", "blockNotifyPosition", "blockMediaLayout",
        "pollIntervalSeconds", "timeFormat", "showSeconds", "defaultView", "density", "motionEnabled",
        "timelineMinSegmentSeconds", "heatmapDays", "ignoredApps", "hiddenTitleApps", "ignoredDomains", "titleRedactionPatterns", "pauseUntil"
    };

    private static string NormalizeNotifyPosition(string? value) => value?.Trim().ToLowerInvariant() switch
    {
        "top-left" => "top-left",
        "top-right" => "top-right",
        "bottom-right" or "right" => "bottom-right",
        _ => "bottom-left"
    };

    private static string NormalizeMediaLayout(string? value) => value?.Trim().ToLowerInvariant() switch
    {
        "thumbnail" => "thumbnail",
        "banner" => "banner",
        _ => "large"
    };

    private static bool HasBlockUnlock(HttpContext ctx) =>
        BlockProtectionService.IsAuthorized(ctx.Request.Headers["X-TimeLens-Unlock"].FirstOrDefault());

    private static int BlockActionStrength(string action) => action switch
    {
        "strict" => 3,
        "kill" => 2,
        "hide" => 1,
        _ => 0
    };

    private static BrowserBlockResponseDto BrowserBlockResponse(string? host)
    {
        if (!LiveStatusStore.Settings.FocusMode || string.IsNullOrWhiteSpace(host))
            return new(true, false, "none", null);

        var entry = (BlockEntryHelper.TryParseBlockEntries(LiveStatusStore.Settings.FocusBlocklist) ?? [])
            .FirstOrDefault(item => !item.IsExpired() && BlockEntryHelper.MatchesDomain(item, host));
        if (entry is null) return new(true, false, "none", null);

        var action = BlockEntryHelper.ActionFor(entry, LiveStatusStore.Settings.BlockAction);
        if (action != "notify") action = "strict";
        var target = entry.I;
        var settings = LiveStatusStore.Settings;
        var mediaUrl = string.IsNullOrEmpty(settings.BlockImageVersion)
            ? null
            : $"http://127.0.0.1:{DefaultPort}/api/block/media?v={Uri.EscapeDataString(settings.BlockImageVersion)}";
        var presentation = new BrowserBlockPresentationDto(
            target,
            BlockNotification.FormatTitle(settings.BlockTitle, target, action),
            BlockNotification.Format(settings.BlockMessage, target, action),
            mediaUrl,
            mediaUrl,
            settings.BlockMediaType,
            Math.Clamp(settings.BlockNotifyIntervalSeconds, 5, 86400),
            NormalizeNotifyPosition(settings.BlockNotifyPosition),
            NormalizeMediaLayout(settings.BlockMediaLayout),
            action == "notify",
            "browser");
        return new(true, action == "strict", action, presentation);
    }

    private static bool IsPasswordProtected(BlockEntry entry, string fallback, AppSettings settings) =>
        settings.BlockProtectionScope == "all" ||
        BlockEntryHelper.ActionFor(entry, fallback) == "strict";

    private static bool HasPasswordProtectedTarget(AppSettings settings) =>
        (BlockEntryHelper.TryParseBlockEntries(settings.FocusBlocklist) ?? [])
            .Any(entry => !entry.IsExpired() && IsPasswordProtected(entry, settings.BlockAction, settings));

    private static bool WeakensBlocklist(string currentJson, string nextJson)
    {
        var current = BlockEntryHelper.TryParseBlockEntries(currentJson) ?? [];
        var next = BlockEntryHelper.TryParseBlockEntries(nextJson) ?? [];
        var nextById = next.ToDictionary(entry => entry.I, StringComparer.OrdinalIgnoreCase);
        var settings = LiveStatusStore.Settings;

        foreach (var existing in current.Where(entry => !entry.IsExpired() && IsPasswordProtected(entry, settings.BlockAction, settings)))
        {
            if (!nextById.TryGetValue(existing.I, out var replacement)) return true;
            if (existing.M == "u" && replacement.M != "u") return true;
            if (existing.M == "t" && replacement.M == "t" &&
                DateTime.TryParse(existing.E, null, DateTimeStyles.RoundtripKind, out var existingExpiry) &&
                DateTime.TryParse(replacement.E, null, DateTimeStyles.RoundtripKind, out var replacementExpiry) &&
                replacementExpiry < existingExpiry) return true;
            var fallback = settings.BlockAction;
            if (BlockActionStrength(BlockEntryHelper.ActionFor(replacement, fallback)) <
                BlockActionStrength(BlockEntryHelper.ActionFor(existing, fallback))) return true;
        }
        return false;
    }

    private static bool RequiresBlockUnlock(string name, string value) => name switch
    {
        "focusMode" => LiveStatusStore.Settings.FocusMode && value == "false" && HasPasswordProtectedTarget(LiveStatusStore.Settings),
        "blockAction" => BlockActionStrength(value) < BlockActionStrength(LiveStatusStore.Settings.BlockAction) && HasPasswordProtectedTarget(LiveStatusStore.Settings),
        "focusBlocklist" => WeakensBlocklist(LiveStatusStore.Settings.FocusBlocklist, value),
        _ => false
    };

    private static readonly HashSet<string> InfrastructureExes = new(StringComparer.OrdinalIgnoreCase)
    {
        "ApplicationFrameHost", "TextInputHost", "SystemSettings", "RuntimeBroker",
        "SearchHost", "ShellExperienceHost", "StartMenuExperienceHost", "ctfmon",
        "conhost", "fontdrvhost",
        "svchost", "dwm", "csrss", "smss", "wininit", "winlogon", "services",
        "lsass", "spoolsv", "taskhostw", "sihost",
        "TimeLens.TrayApp", "TimeLens", "NVDisplay.Container", "NVIDIA Share", "nvsphelper64",
        "steamwebhelper", "SteamWebHelper", "SteamService", "SteamClientBootstrapper",
    };
    public static DateTime LastActivityUtc { get; private set; } = DateTime.MinValue;

    [SupportedOSPlatform("windows6.1")]
    public static async Task StartAsync(string dbPath, CancellationToken ct = default,
        Action<string, string>? saveSetting = null,
        Action<bool>? setTrackAudio = null,
        Action<bool>? setTrackInput = null,
        Action<string, string, string, string, int>? upsertRule = null,
        Action<string>? deleteRule = null,
        Func<string, bool>? enforceBlock = null,
        Action<string>? showBlockPreview = null,
        Action<string, string>? recordBlockAttempt = null,
        UpdateService? updateService = null,
        Action? requestShutdown = null,
        Action? clearActivityData = null,
        int port = DefaultPort,
        bool requireAuthentication = true,
        Func<string, string?, string?, string>? classify = null)
    {
        var dashboardPath = Path.Combine(
            AppContext.BaseDirectory, "dashboard");

        var analytics = new AnalyticsService(dbPath);
        var offline = new OfflineTimeService(dbPath);

        var builder = WebApplication.CreateSlimBuilder(new WebApplicationOptions
        {
            // Shortcuts and Windows startup need not use the installation folder as CWD.
            ContentRootPath = AppContext.BaseDirectory
        });
        builder.WebHost.UseUrls($"http://127.0.0.1:{port}");
        builder.WebHost.ConfigureKestrel(options =>
            options.Limits.MaxRequestBodySize = MaxBlockVideoBytes * 3L);

        builder.Services.ConfigureHttpJsonOptions(o =>
        {
            o.SerializerOptions.TypeInfoResolverChain.Insert(0, AppJsonContext.Default);
        });

        await using var app = builder.Build();
        var apiSecurity = new LocalApiSecurity(dbPath);
        var extensionReadPaths = new HashSet<string>(StringComparer.OrdinalIgnoreCase)
        {
            "/api/extension/settings", "/api/browser-block-state", "/api/block/media", "/api/block/image"
        };
        var extensionPostPaths = new HashSet<string>(StringComparer.OrdinalIgnoreCase)
        {
            "/api/extension-heartbeat", "/api/browser-event", "/api/browser-input",
            "/api/browser-leave", "/api/browser-heartbeat", "/api/audible-status", "/api/media-state"
        };

        app.Use(async (ctx, next) =>
        {
            ctx.Response.Headers.XContentTypeOptions = "nosniff";
            ctx.Response.Headers["Referrer-Policy"] = "no-referrer";
            ctx.Response.Headers["X-Frame-Options"] = "DENY";
            ctx.Response.Headers.ContentSecurityPolicy = "default-src 'self'; img-src 'self' data:; style-src 'self' 'unsafe-inline'; connect-src 'self'; object-src 'none'; frame-ancestors 'none'; base-uri 'self'";

            var isMediaUpload = HttpMethods.IsPost(ctx.Request.Method) &&
                (ctx.Request.Path.Equals("/api/block/media", StringComparison.OrdinalIgnoreCase) ||
                 ctx.Request.Path.Equals("/api/block/image", StringComparison.OrdinalIgnoreCase));
            if (ctx.Request.Path.StartsWithSegments("/api"))
                ctx.Response.Headers.CacheControl = "no-store";
            var requestLimit = isMediaUpload ? MaxBlockVideoBytes * 3L : 128L * 1024;
            var bodyFeature = ctx.Features.Get<Microsoft.AspNetCore.Http.Features.IHttpMaxRequestBodySizeFeature>();
            if (bodyFeature is { IsReadOnly: false }) bodyFeature.MaxRequestBodySize = requestLimit;
            if (ctx.Request.ContentLength > requestLimit)
            {
                ctx.Response.StatusCode = StatusCodes.Status413PayloadTooLarge;
                return;
            }

            if (!requireAuthentication)
            {
                await next();
                return;
            }

            var host = ctx.Request.Host.Host;
            if (!host.Equals("127.0.0.1", StringComparison.OrdinalIgnoreCase) &&
                !host.Equals("localhost", StringComparison.OrdinalIgnoreCase))
            {
                ctx.Response.StatusCode = StatusCodes.Status400BadRequest;
                return;
            }

            var origin = ctx.Request.Headers.Origin.ToString();
            var localOrigin = $"http://127.0.0.1:{port}";
            var localHostOrigin = $"http://localhost:{port}";
            var isExtensionOrigin = origin.StartsWith("moz-extension://", StringComparison.OrdinalIgnoreCase) ||
                origin.StartsWith("chrome-extension://", StringComparison.OrdinalIgnoreCase);
            if (!string.IsNullOrEmpty(origin) && origin != localOrigin && origin != localHostOrigin && !isExtensionOrigin)
            {
                ctx.Response.StatusCode = StatusCodes.Status403Forbidden;
                return;
            }

            if (isExtensionOrigin)
            {
                ctx.Response.Headers.AccessControlAllowOrigin = origin;
                ctx.Response.Headers.Vary = "Origin";
                ctx.Response.Headers.AccessControlAllowHeaders = $"Content-Type, {LocalApiSecurity.ExtensionHeaderName}, X-TimeLens-Extension-Version";
                ctx.Response.Headers.AccessControlAllowMethods = "GET, POST, OPTIONS";
            }

            if (HttpMethods.IsOptions(ctx.Request.Method))
            {
                if (!isExtensionOrigin)
                {
                    ctx.Response.StatusCode = StatusCodes.Status403Forbidden;
                    return;
                }
                ctx.Response.StatusCode = StatusCodes.Status204NoContent;
                return;
            }

            if ((HttpMethods.IsPost(ctx.Request.Method) || HttpMethods.IsPut(ctx.Request.Method) ||
                 HttpMethods.IsPatch(ctx.Request.Method)) && ctx.Request.ContentLength is > 0 &&
                ctx.Request.ContentType?.StartsWith("application/json", StringComparison.OrdinalIgnoreCase) != true)
            {
                ctx.Response.StatusCode = StatusCodes.Status415UnsupportedMediaType;
                return;
            }

            var path = ctx.Request.Path.Value ?? "";
            if (!path.StartsWith("/api/", StringComparison.OrdinalIgnoreCase))
            {
                if (HttpMethods.IsGet(ctx.Request.Method)) apiSecurity.IssueDashboardCookie(ctx);
                await next();
                return;
            }

            if (path.Equals("/api/pair/exchange", StringComparison.OrdinalIgnoreCase))
            {
                if (!isExtensionOrigin)
                {
                    ctx.Response.StatusCode = StatusCodes.Status403Forbidden;
                    return;
                }
                await next();
                return;
            }

            var isExtensionRoute = (HttpMethods.IsGet(ctx.Request.Method) && extensionReadPaths.Contains(path)) ||
                (HttpMethods.IsPost(ctx.Request.Method) && extensionPostPaths.Contains(path));
            if (isExtensionRoute && apiSecurity.IsExtension(ctx))
            {
                await next();
                return;
            }

            if (!apiSecurity.IsDashboard(ctx))
            {
                ctx.Response.StatusCode = StatusCodes.Status401Unauthorized;
                ctx.Response.ContentType = "application/json";
                await ctx.Response.WriteAsync("{\"error\":\"TimeLens authorization required\"}");
                return;
            }

            // An open dashboard must not lose its session after twelve hours of use.
            apiSecurity.IssueDashboardCookie(ctx);
            await next();
        });

        // The SPA entry point must never be reused across application upgrades. Embedded
        // files otherwise share a stable timestamp, so a browser can receive a 304 for an
        // old index.html and keep loading the previous hashed JavaScript bundle.
        app.Use(async (ctx, next) =>
        {
            var path = ctx.Request.Path;
            var isDashboardEntry = path == "/" || path == "/index.html" ||
                (!Path.HasExtension(path.Value) &&
                 !path.StartsWithSegments("/api") &&
                 !path.StartsWithSegments("/extension"));
            var mustBeFresh = isDashboardEntry;

            if (mustBeFresh)
            {
                ctx.Request.Headers.Remove("If-None-Match");
                ctx.Request.Headers.Remove("If-Modified-Since");
                ctx.Response.OnStarting(() =>
                {
                    ctx.Response.Headers.CacheControl = "no-store, no-cache, max-age=0, must-revalidate";
                    ctx.Response.Headers.Pragma = "no-cache";
                    ctx.Response.Headers.Expires = "0";
                    ctx.Response.Headers.Remove("ETag");
                    ctx.Response.Headers.Remove("Last-Modified");
                    return Task.CompletedTask;
                });
            }

            await next();
        });

        app.Use(async (ctx, next) =>
        {
            try
            {
                LastActivityUtc = DateTime.UtcNow;
                await next();
            }
            catch (Exception ex)
            {
                WriteBoundedLog(Path.Combine(Path.GetDirectoryName(dbPath)!, "api_error.log"),
                    $"{DateTime.UtcNow:o} {ctx.Request.Method} {ctx.Request.Path}: {ex}{Environment.NewLine}");
                if (ctx.Response.HasStarted) throw;
                ctx.Response.StatusCode = ex is System.Text.Json.JsonException or BadHttpRequestException ? 400 : 500;
                ctx.Response.ContentType = "application/json";
                await ctx.Response.WriteAsync(ctx.Response.StatusCode == 400
                    ? "{\"error\":\"Invalid request\"}"
                    : "{\"error\":\"The local service could not complete the request\"}");
            }
        });

        // Try embedded dashboard first (single-file deployment), fall back to physical folder
        var entryAsm = Assembly.GetEntryAssembly();
        StaticFileOptions? staticOpts = null;

        if (entryAsm is not null)
        {
            var embedded = new EmbeddedDashboardProvider(entryAsm);
            if (embedded.GetFileInfo("index.html").Exists)
            {
                staticOpts = new StaticFileOptions
                {
                    FileProvider = embedded,
                    OnPrepareResponse = context => SetStaticAssetCacheHeaders(context.Context)
                };
            }
        }

        if (staticOpts is null && Directory.Exists(dashboardPath))
        {
            staticOpts = new StaticFileOptions
            {
                FileProvider = new Microsoft.Extensions.FileProviders.PhysicalFileProvider(dashboardPath),
                OnPrepareResponse = context => SetStaticAssetCacheHeaders(context.Context)
            };
        }

        if (staticOpts is not null)
        {
            app.UseStaticFiles(staticOpts);
            app.MapFallbackToFile("index.html", staticOpts);
        }

        app.MapGet("/api/settings", async (HttpContext ctx) =>
        {
            ctx.Response.StatusCode = 200;
            ctx.Response.ContentType = "application/json";
            await ctx.Response.WriteAsJsonAsync(
                LiveStatusStore.Settings, AppJsonContext.Default.AppSettings);
        });

        app.MapGet("/api/offline/pending", async (HttpContext ctx) =>
            await ctx.Response.WriteAsJsonAsync(offline.Pending(), AppJsonContext.Default.IdleReviewArray));
        app.MapGet("/api/offline", async (HttpContext ctx) =>
        {
            var date = DateTime.Now.Date;
            var query = ctx.Request.Query["date"].FirstOrDefault();
            if (query is not null && !DateTime.TryParseExact(query, "yyyy-MM-dd", CultureInfo.InvariantCulture, DateTimeStyles.None, out date))
            { ctx.Response.StatusCode = 400; return; }
            await ctx.Response.WriteAsJsonAsync(offline.Read(date), AppJsonContext.Default.OfflineEntryArray);
        });
        app.MapPost("/api/offline", async (HttpContext ctx) =>
        {
            var request = await ctx.Request.ReadFromJsonAsync(AppJsonContext.Default.OfflineRequest);
            try
            {
                if (request is null) throw new ArgumentException("Missing offline activity.");
                offline.Save(request);
                await ctx.Response.WriteAsync("{\"ok\":true}");
            }
            catch (ArgumentException ex)
            {
                ctx.Response.StatusCode = 400;
                await ctx.Response.WriteAsJsonAsync(new[] { ex.Message }, AppJsonContext.Default.StringArray);
            }
        });
        app.MapDelete("/api/offline/{id:long}", (HttpContext ctx) =>
        {
            if (!long.TryParse(ctx.Request.RouteValues["id"]?.ToString(), out var id)) { ctx.Response.StatusCode = 400; return Task.CompletedTask; }
            offline.Delete(id); ctx.Response.StatusCode = 204; return Task.CompletedTask;
        });

        app.MapGet("/api/extension/settings", async (HttpContext ctx) =>
        {
            var settings = LiveStatusStore.Settings;
            var privacyRules = settings.IgnoredApps.Length > 0 || settings.HiddenTitleApps.Length > 0 || settings.IgnoredDomains.Length > 0 || settings.TitleRedactionPatterns.Length > 0;
            var currentCompanion = PrivacyPolicy.SupportsCompanionPrivacy(ctx.Request.Headers["X-TimeLens-Extension-Version"].FirstOrDefault());
            // Legacy companions cannot apply exclusion rules before their own queue
            // persistence. Fail closed until they are upgraded when filters are used.
            var canCollect = !PrivacyPolicy.IsPaused && (!privacyRules || currentCompanion);
            ctx.Response.ContentType = "application/json";
            await using var json = new System.Text.Json.Utf8JsonWriter(ctx.Response.BodyWriter);
            json.WriteStartObject();
            json.WriteBoolean("trackBrowser", settings.TrackBrowser && canCollect);
            json.WriteBoolean("trackInput", settings.TrackInput && canCollect);
            json.WriteBoolean("trackAudio", settings.TrackAudio && canCollect);
            json.WriteBoolean("focusMode", settings.FocusMode);
            json.WriteString("browserUrlMode", settings.BrowserUrlMode);
            json.WriteBoolean("browserStoreTitles", settings.BrowserStoreTitles);
            json.WriteString("ignoredDomains", settings.IgnoredDomains);
            json.WriteString("ignoredApps", settings.IgnoredApps);
            json.WriteString("titleRedactionPatterns", settings.TitleRedactionPatterns);
            json.WriteBoolean("hideBrowserTitles", PrivacyPolicy.HideBrowserTitles);
            json.WriteString("collectionSince", settings.CollectionSince);
            json.WriteEndObject();
            await json.FlushAsync(ctx.RequestAborted);
        });

        app.MapPost("/api/pair/code", async (HttpContext ctx) =>
        {
            var code = apiSecurity.CreatePairCode();
            ctx.Response.ContentType = "application/json";
            await ctx.Response.WriteAsync($$"""{"code":"{{code}}","expiresInSeconds":120,"pairingRevision":{{apiSecurity.PairingRevision}}}""");
        });

        app.MapPost("/api/pair/exchange", async (HttpContext ctx) =>
        {
            using var doc = await System.Text.Json.JsonDocument.ParseAsync(ctx.Request.Body, cancellationToken: ctx.RequestAborted);
            var code = doc.RootElement.TryGetProperty("code", out var codeProperty) ? codeProperty.GetString() ?? "" : "";
            var token = apiSecurity.ExchangePairCode(code);
            if (token is null)
            {
                ctx.Response.StatusCode = StatusCodes.Status401Unauthorized;
                await ctx.Response.WriteAsync("{\"error\":\"Pairing code is invalid or expired\"}");
                return;
            }
            ctx.Response.ContentType = "application/json";
            await ctx.Response.WriteAsync($$"""{"token":"{{token}}"}""");
        });

        app.MapPost("/api/pair/revoke", async (HttpContext ctx) =>
        {
            apiSecurity.RevokeExtension();
            ctx.Response.ContentType = "application/json";
            await ctx.Response.WriteAsync("{\"ok\":true}");
        });

        app.MapGet("/api/release-notice", async (HttpContext ctx) =>
        {
            var values = new Dictionary<string, string>(StringComparer.Ordinal);
            await using var conn = new Microsoft.Data.Sqlite.SqliteConnection($"Data Source={dbPath}");
            await conn.OpenAsync(ctx.RequestAborted);
            await using var cmd = conn.CreateCommand();
            cmd.CommandText = "SELECT key,value FROM settings WHERE key IN ('release_notice_pending','release_notice_version','release_notice_from','release_notice_kind')";
            await using var reader = await cmd.ExecuteReaderAsync(ctx.RequestAborted);
            while (await reader.ReadAsync(ctx.RequestAborted)) values[reader.GetString(0)] = reader.GetString(1);
            ctx.Response.ContentType = "application/json";
            await using var json = new System.Text.Json.Utf8JsonWriter(ctx.Response.BodyWriter);
            json.WriteStartObject();
            json.WriteBoolean("pending", values.GetValueOrDefault("release_notice_pending") == "true");
            json.WriteString("version", values.GetValueOrDefault("release_notice_version") ?? "");
            json.WriteString("fromVersion", values.GetValueOrDefault("release_notice_from") ?? "");
            json.WriteString("kind", values.GetValueOrDefault("release_notice_kind") ?? "update");
            json.WriteEndObject();
            await json.FlushAsync(ctx.RequestAborted);
        });

        app.MapPost("/api/release-notice/dismiss", async (HttpContext ctx) =>
        {
            if (saveSetting is not null) saveSetting("release_notice_pending", "false");
            else
            {
                await using var conn = new Microsoft.Data.Sqlite.SqliteConnection($"Data Source={dbPath}");
                await conn.OpenAsync(ctx.RequestAborted);
                await using var cmd = conn.CreateCommand();
                cmd.CommandText = "INSERT INTO settings(key,value) VALUES('release_notice_pending','false') ON CONFLICT(key) DO UPDATE SET value='false'";
                await cmd.ExecuteNonQueryAsync(ctx.RequestAborted);
            }
            ctx.Response.ContentType = "application/json";
            await ctx.Response.WriteAsync("{\"ok\":true}", ctx.RequestAborted);
        });

        app.MapGet("/api/update/status", async (HttpContext ctx) =>
        {
            if (updateService is null)
            {
                ctx.Response.StatusCode = 503;
                return;
            }
            var status = await updateService.CheckAsync(ctx.RequestAborted);
            await ctx.Response.WriteAsJsonAsync(status, AppJsonContext.Default.UpdateStatusDto);
        });

        app.MapPost("/api/update/install", async (HttpContext ctx) =>
        {
            if (updateService is null)
            {
                ctx.Response.StatusCode = 503;
                return;
            }
            if (!string.Equals(ctx.Request.Headers["X-TimeLens-Update"].FirstOrDefault(), "install", StringComparison.Ordinal))
            {
                ctx.Response.StatusCode = 403;
                return;
            }

            var status = await updateService.DownloadAndStageAsync(ctx.RequestAborted);
            if (status.Error is not null) ctx.Response.StatusCode = StatusCodes.Status502BadGateway;
            await ctx.Response.WriteAsJsonAsync(status, AppJsonContext.Default.UpdateStatusDto);
            if (status.Restarting && requestShutdown is not null)
            {
                _ = Task.Run(async () =>
                {
                    await Task.Delay(750);
                    requestShutdown();
                });
            }
        });

        app.MapPost("/api/app/exit", async (HttpContext ctx) =>
        {
            if (BlockExitPolicy.RequiresUnlock(LiveStatusStore.Settings) && BlockProtectionService.IsEnabled(dbPath) && !HasBlockUnlock(ctx))
            {
                ctx.Response.StatusCode = StatusCodes.Status423Locked;
                await ctx.Response.WriteAsync("{\"error\":\"Password required to exit while blocks are protected\",\"code\":\"block_locked\"}");
                return;
            }

            ctx.Response.ContentType = "application/json";
            await ctx.Response.WriteAsync("{\"ok\":true}");
            if (requestShutdown is not null)
            {
                _ = Task.Run(async () =>
                {
                    await Task.Delay(250);
                    requestShutdown();
                });
            }
        });

        app.MapPost("/api/block/protection/setup", async (HttpContext ctx) =>
        {
            if (BlockProtectionService.IsEnabled(dbPath))
            {
                ctx.Response.StatusCode = 409;
                await ctx.Response.WriteAsync("{\"error\":\"Block protection is already enabled\"}");
                return;
            }
            using var doc = await System.Text.Json.JsonDocument.ParseAsync(ctx.Request.Body);
            var password = doc.RootElement.TryGetProperty("password", out var prop) ? prop.GetString() ?? "" : "";
            try
            {
                BlockProtectionService.SetPassword(dbPath, password);
                LiveStatusStore.Settings = LiveStatusStore.Settings with { BlockProtectionEnabled = true };
                ctx.Response.ContentType = "application/json";
                await ctx.Response.WriteAsync("{\"ok\":true}");
            }
            catch (ArgumentException ex)
            {
                ctx.Response.StatusCode = 400;
                await ctx.Response.WriteAsync($"{{\"error\":\"{ex.Message}\"}}");
            }
        });

        app.MapPost("/api/block/protection/unlock", async (HttpContext ctx) =>
        {
            if (!BlockProtectionService.IsEnabled(dbPath))
            {
                ctx.Response.StatusCode = 409;
                await ctx.Response.WriteAsync("{\"error\":\"Block protection is not enabled\"}");
                return;
            }
            using var doc = await System.Text.Json.JsonDocument.ParseAsync(ctx.Request.Body);
            var password = doc.RootElement.TryGetProperty("password", out var prop) ? prop.GetString() ?? "" : "";
            var token = BlockProtectionService.TryUnlock(dbPath, password, out var retryAfter);
            if (token is null)
            {
                ctx.Response.StatusCode = retryAfter > 0 ? 429 : 401;
                ctx.Response.ContentType = "application/json";
                await ctx.Response.WriteAsync(retryAfter > 0
                    ? $"{{\"error\":\"Too many attempts. Try again in {retryAfter} seconds\",\"retryAfterSeconds\":{retryAfter}}}"
                    : "{\"error\":\"Incorrect password\"}");
                return;
            }
            ctx.Response.ContentType = "application/json";
            await ctx.Response.WriteAsync($"{{\"token\":\"{token}\",\"expiresInSeconds\":300}}");
        });

        app.MapPost("/api/block/protection/change", async (HttpContext ctx) =>
        {
            using var doc = await System.Text.Json.JsonDocument.ParseAsync(ctx.Request.Body);
            var currentPassword = doc.RootElement.TryGetProperty("currentPassword", out var currentProp) ? currentProp.GetString() ?? "" : "";
            var newPassword = doc.RootElement.TryGetProperty("newPassword", out var newProp) ? newProp.GetString() ?? "" : "";
            var verified = BlockProtectionService.TryUnlock(dbPath, currentPassword, out var retryAfter);
            if (verified is null)
            {
                ctx.Response.StatusCode = retryAfter > 0 ? 429 : 401;
                await ctx.Response.WriteAsync("{\"error\":\"Current password is incorrect\"}");
                return;
            }
            try
            {
                BlockProtectionService.SetPassword(dbPath, newPassword);
                ctx.Response.ContentType = "application/json";
                await ctx.Response.WriteAsync("{\"ok\":true}");
            }
            catch (ArgumentException ex)
            {
                ctx.Response.StatusCode = 400;
                await ctx.Response.WriteAsync($"{{\"error\":\"{ex.Message}\"}}");
            }
        });

        app.MapPost("/api/block/protection/disable", async (HttpContext ctx) =>
        {
            using var doc = await System.Text.Json.JsonDocument.ParseAsync(ctx.Request.Body);
            var password = doc.RootElement.TryGetProperty("password", out var prop) ? prop.GetString() ?? "" : "";
            var verified = BlockProtectionService.TryUnlock(dbPath, password, out var retryAfter);
            if (verified is null)
            {
                ctx.Response.StatusCode = retryAfter > 0 ? 429 : 401;
                await ctx.Response.WriteAsync("{\"error\":\"Password is incorrect\"}");
                return;
            }
            BlockProtectionService.Disable(dbPath);
            LiveStatusStore.Settings = LiveStatusStore.Settings with { BlockProtectionEnabled = false };
            ctx.Response.ContentType = "application/json";
            await ctx.Response.WriteAsync("{\"ok\":true}");
        });

        app.MapPost("/api/settings", async (HttpContext ctx) =>
        {
            if (ctx.Request.ContentLength is > 64 * 1024)
            {
                ctx.Response.StatusCode = StatusCodes.Status413PayloadTooLarge;
                return;
            }
            using var sr = new System.IO.StreamReader(ctx.Request.Body);
            var body = await sr.ReadToEndAsync();
            using var doc = System.Text.Json.JsonDocument.Parse(body);
            if (doc.RootElement.ValueKind != System.Text.Json.JsonValueKind.Object)
            {
                ctx.Response.StatusCode = 400;
                await ctx.Response.WriteAsync("{\"error\":\"Settings must be a non-empty object\"}");
                return;
            }
            var properties = doc.RootElement.EnumerateObject().ToArray();
            if (properties.Length == 0 || properties.Select(prop => prop.Name).Distinct(StringComparer.Ordinal).Count() != properties.Length)
            {
                ctx.Response.StatusCode = 400;
                await ctx.Response.WriteAsync("{\"error\":\"Settings must contain unique property names\"}");
                return;
            }

            // Reject protected/unknown names before applying any item in a batch.
            if (properties.Any(prop => !PublicSettingNames.Contains(prop.Name)))
            {
                ctx.Response.StatusCode = 400;
                await ctx.Response.WriteAsync("{\"error\":\"Unknown or protected setting\"}");
                return;
            }
            if (properties.Any(prop => prop.Name == "retentionDays" &&
                prop.Value.GetRawText() is not ("30" or "60" or "90" or "180" or "365" or "730")))
            {
                ctx.Response.StatusCode = 400;
                await ctx.Response.WriteAsync("{\"error\":\"Invalid retention period\"}");
                return;
            }

            var normalizedSettings = new List<(string Name, string Value)>(properties.Length);
            foreach (var prop in properties)
            {
                if (!PublicSettingNames.Contains(prop.Name))
                {
                    ctx.Response.StatusCode = 400;
                    await ctx.Response.WriteAsync("{\"error\":\"Unknown or protected setting\"}");
                    return;
                }
                var value = prop.Value.ValueKind switch
                {
                    System.Text.Json.JsonValueKind.True => "true",
                    System.Text.Json.JsonValueKind.False => "false",
                    System.Text.Json.JsonValueKind.String => prop.Value.GetString() ?? "",
                    _ => prop.Value.GetRawText()
                };
                if (prop.Name is "ignoredApps" or "hiddenTitleApps" or "ignoredDomains" or "titleRedactionPatterns" or "pauseUntil")
                {
                    try
                    {
                        if (prop.Value.ValueKind != System.Text.Json.JsonValueKind.String) throw new ArgumentException("Privacy settings must be strings.");
                        PrivacyPolicy.ValidateSetting(prop.Name, value);
                    }
                    catch (ArgumentException ex)
                    {
                        ctx.Response.StatusCode = 400;
                        await ctx.Response.WriteAsJsonAsync(new[] { ex.Message }, AppJsonContext.Default.StringArray);
                        return;
                    }
                }

                if (prop.Name is "offlineWorkEnabled" or "trackAudio" or "trackBrowser" or "trackInput" or "timelineGrouped" or
                    "showTitles" or "showSeconds" or "breakReminder" or "motionEnabled" or "browserStoreTitles" && prop.Value.ValueKind is not
                    (System.Text.Json.JsonValueKind.True or System.Text.Json.JsonValueKind.False))
                {
                    ctx.Response.StatusCode = 400;
                    await ctx.Response.WriteAsync("{\"error\":\"Toggle settings must be booleans\"}");
                    return;
                }
                if (prop.Name == "idleThresholdSeconds" &&
                    (!int.TryParse(value, out var idleSeconds) || idleSeconds < 15 || idleSeconds > 3600))
                {
                    ctx.Response.StatusCode = 400;
                    await ctx.Response.WriteAsync("{\"error\":\"Idle threshold must be between 15 and 3600 seconds\"}");
                    return;
                }
                if (prop.Name == "retentionDays" && value is not ("30" or "60" or "90" or "180" or "365" or "730"))
                {
                    ctx.Response.StatusCode = 400;
                    await ctx.Response.WriteAsync("{\"error\":\"Invalid retention period\"}");
                    return;
                }
                if (prop.Name == "breakIntervalMinutes" &&
                    (!int.TryParse(value, out var breakMinutes) || breakMinutes < 5 || breakMinutes > 240))
                {
                    ctx.Response.StatusCode = 400;
                    await ctx.Response.WriteAsync("{\"error\":\"Break interval must be between 5 and 240 minutes\"}");
                    return;
                }
                if (prop.Name == "pollIntervalSeconds" &&
                    (!int.TryParse(value, out var pollSeconds) || pollSeconds < 5 || pollSeconds > 300))
                {
                    ctx.Response.StatusCode = 400;
                    await ctx.Response.WriteAsync("{\"error\":\"Polling interval must be between 5 and 300 seconds\"}");
                    return;
                }
                if (prop.Name == "theme" && value is not ("default" or "terminal" or "copper" or "arctic" or "moss" or "crimson" or "gold" or "ember" or "rose" or "clay" or "sunset" or "paper"))
                {
                    ctx.Response.StatusCode = 400;
                    await ctx.Response.WriteAsync("{\"error\":\"Invalid theme\"}");
                    return;
                }
                if (prop.Name == "timeFormat" && value is not ("12h" or "24h"))
                {
                    ctx.Response.StatusCode = 400;
                    await ctx.Response.WriteAsync("{\"error\":\"Invalid time format\"}");
                    return;
                }
                if (prop.Name == "browserUrlMode" && value is not ("domain" or "path" or "full"))
                {
                    ctx.Response.StatusCode = 400;
                    await ctx.Response.WriteAsync("{\"error\":\"Invalid browser URL privacy level\"}");
                    return;
                }

                if (prop.Name == "blockAction" && value is not ("notify" or "hide" or "kill" or "strict"))
                {
                    ctx.Response.StatusCode = 400;
                    await ctx.Response.WriteAsync("{\"error\":\"Invalid block action\"}");
                    return;
                }
                if (prop.Name == "focusMode" && prop.Value.ValueKind is not
                    (System.Text.Json.JsonValueKind.True or System.Text.Json.JsonValueKind.False))
                {
                    ctx.Response.StatusCode = 400;
                    await ctx.Response.WriteAsync("{\"error\":\"focusMode must be a boolean\"}");
                    return;
                }
                if (prop.Name is "blockTitle" or "blockMessage")
                {
                    if (prop.Value.ValueKind != System.Text.Json.JsonValueKind.String)
                    {
                        ctx.Response.StatusCode = 400;
                        await ctx.Response.WriteAsync("{\"error\":\"Block notification text must be a string\"}");
                        return;
                    }
                    var limit = prop.Name == "blockTitle"
                        ? BlockNotification.MaxTitleLength
                        : BlockNotification.MaxMessageLength;
                    if (value.Length > limit)
                    {
                        ctx.Response.StatusCode = 400;
                        await ctx.Response.WriteAsync($"{{\"error\":\"{prop.Name} must be {limit} characters or fewer\"}}");
                        return;
                    }
                    value = prop.Name == "blockTitle"
                        ? BlockNotification.NormalizeTitle(value)
                        : BlockNotification.NormalizeMessage(value);
                }
                if (prop.Name == "blockNotifyIntervalSeconds" &&
                    (!int.TryParse(value, out var notifyInterval) || notifyInterval < 5 || notifyInterval > 86400))
                {
                    ctx.Response.StatusCode = 400;
                    await ctx.Response.WriteAsync("{\"error\":\"Reminder interval must be between 5 seconds and 24 hours\"}");
                    return;
                }
                if (prop.Name == "blockNotifyPosition")
                {
                    value = value switch { "left" => "bottom-left", "right" => "bottom-right", _ => value };
                    if (value is not ("top-left" or "top-right" or "bottom-left" or "bottom-right"))
                    {
                        ctx.Response.StatusCode = 400;
                        await ctx.Response.WriteAsync("{\"error\":\"Invalid reminder position\"}");
                        return;
                    }
                }
                if (prop.Name == "blockMediaLayout" && value is not ("thumbnail" or "large" or "banner"))
                {
                    ctx.Response.StatusCode = 400;
                    await ctx.Response.WriteAsync("{\"error\":\"Invalid reminder media size\"}");
                    return;
                }
                if (prop.Name == "autoStart" && prop.Value.ValueKind is not
                    (System.Text.Json.JsonValueKind.True or System.Text.Json.JsonValueKind.False))
                {
                    ctx.Response.StatusCode = 400;
                    await ctx.Response.WriteAsync("{\"error\":\"autoStart must be a boolean\"}");
                    return;
                }
                if (prop.Name == "defaultView" && value is not ("today" or "history" or "apps" or "browser" or "timeline" or "block" or "rules" or "settings"))
                {
                    ctx.Response.StatusCode = 400;
                    await ctx.Response.WriteAsync("{\"error\":\"Invalid default view\"}");
                    return;
                }
                if (prop.Name == "density" && value is not ("comfortable" or "compact"))
                {
                    ctx.Response.StatusCode = 400;
                    await ctx.Response.WriteAsync("{\"error\":\"Invalid interface density\"}");
                    return;
                }
                if (prop.Name == "motionEnabled" && prop.Value.ValueKind is not
                    (System.Text.Json.JsonValueKind.True or System.Text.Json.JsonValueKind.False))
                {
                    ctx.Response.StatusCode = 400;
                    await ctx.Response.WriteAsync("{\"error\":\"motionEnabled must be a boolean\"}");
                    return;
                }
                if (prop.Name == "timelineMinSegmentSeconds" && value is not ("30" or "60" or "120" or "300"))
                {
                    ctx.Response.StatusCode = 400;
                    await ctx.Response.WriteAsync("{\"error\":\"Invalid timeline threshold\"}");
                    return;
                }
                if (prop.Name == "heatmapDays" && value is not ("91" or "182" or "365"))
                {
                    ctx.Response.StatusCode = 400;
                    await ctx.Response.WriteAsync("{\"error\":\"Invalid heatmap range\"}");
                    return;
                }
                if (prop.Name == "focusBlocklist")
                {
                    var entries = BlockEntryHelper.TryParseBlockEntries(value) ?? [];
                    if (value != "[]" && entries.Length == 0)
                    {
                        ctx.Response.StatusCode = 400;
                        await ctx.Response.WriteAsync("{\"error\":\"Invalid blocklist\"}");
                        return;
                    }
                    if (entries.Any(entry => BlockEntryHelper.IsProtected(entry.I) ||
                        BlockEntryHelper.IsUnsafeShellAction(entry, LiveStatusStore.Settings.BlockAction)))
                    {
                        ctx.Response.StatusCode = 400;
                        await ctx.Response.WriteAsync("{\"error\":\"Critical Windows targets cannot be blocked; File Explorer supports Hide only\"}");
                        return;
                    }
                    value = BlockEntryHelper.Serialize(entries);
                }
                if (prop.Name == "blockProtectionEnabled")
                {
                    ctx.Response.StatusCode = 400;
                    await ctx.Response.WriteAsync("{\"error\":\"Use the block protection endpoints\"}");
                    return;
                }
                if (LiveStatusStore.Settings.BlockProtectionEnabled && RequiresBlockUnlock(prop.Name, value) && !HasBlockUnlock(ctx))
                {
                    ctx.Response.StatusCode = 423;
                    ctx.Response.ContentType = "application/json";
                    await ctx.Response.WriteAsync("{\"error\":\"Password required to weaken protected blocks\",\"code\":\"block_locked\"}");
                    return;
                }
                normalizedSettings.Add((prop.Name, value));
            }

            // Do not mutate persistent or live state until every value in the batch
            // has passed validation. This prevents a rejected request applying a prefix.
            foreach (var (name, value) in normalizedSettings)
            {
                saveSetting?.Invoke(name switch
                {
                    "offlineWorkEnabled" => "offline_work_enabled",
                    "trackAudio" => "track_audio",
                    "trackBrowser" => "track_browser",
                    "trackInput" => "track_input",
                    "browserUrlMode" => "browser_url_mode",
                    "browserStoreTitles" => "browser_store_titles",
                    "idleThresholdSeconds" => "idle_threshold_seconds",
                    "theme" => "theme",
                    "timelineGrouped" => "timeline_grouped",
                    "autoStart" => "auto_start",
                    "retentionDays" => "retention_days",
                    "showTitles" => "show_titles",
                    "breakReminder" => "break_reminder",
                    "breakIntervalMinutes" => "break_interval_minutes",
                    "focusMode" => "focus_mode",
                    "focusBlocklist" => "focus_blocklist",
                    "blockAction" => "block_action",
                    "blockTitle" => "block_title",
                    "blockMessage" => "block_message",
                    "blockNotifyIntervalSeconds" => "block_notify_interval_seconds",
                    "blockNotifyPosition" => "block_notify_position",
                    "blockMediaLayout" => "block_media_layout",
                    "pollIntervalSeconds" => "poll_interval_seconds",
                    "timeFormat" => "time_format",
                    "showSeconds" => "show_seconds",
                    "defaultView" => "default_view",
                    "density" => "density",
                    "motionEnabled" => "motion_enabled",
                    "timelineMinSegmentSeconds" => "timeline_min_segment_seconds",
                    "heatmapDays" => "heatmap_days",
                    "ignoredApps" => "ignored_apps",
                    "hiddenTitleApps" => "hidden_title_apps",
                    "ignoredDomains" => "ignored_domains",
                    "titleRedactionPatterns" => "title_redaction_patterns",
                    "pauseUntil" => "pause_until",
                    _ => name
                }, value);

                // Apply live toggles
                switch (name)
                {
                    case "offlineWorkEnabled": LiveStatusStore.Settings = LiveStatusStore.Settings with { OfflineWorkEnabled = value == "true" }; break;
                    case "ignoredApps": LiveStatusStore.Settings = LiveStatusStore.Settings with { IgnoredApps = value }; break;
                    case "hiddenTitleApps": LiveStatusStore.Settings = LiveStatusStore.Settings with { HiddenTitleApps = value }; break;
                    case "ignoredDomains": LiveStatusStore.Settings = LiveStatusStore.Settings with { IgnoredDomains = value }; break;
                    case "titleRedactionPatterns": LiveStatusStore.Settings = LiveStatusStore.Settings with { TitleRedactionPatterns = value }; break;
                    case "pauseUntil": LiveStatusStore.Settings = LiveStatusStore.Settings with { PauseUntil = value }; break;
                    case "trackAudio":
                        setTrackAudio?.Invoke(value == "true");
                        break;
                    case "trackInput":
                        setTrackInput?.Invoke(value == "true");
                        break;
                    case "trackBrowser":
                        LiveStatusStore.Settings = LiveStatusStore.Settings with
                        {
                            TrackBrowser = value == "true"
                        };
                        break;
                    case "browserUrlMode":
                        LiveStatusStore.Settings = LiveStatusStore.Settings with { BrowserUrlMode = value };
                        break;
                    case "browserStoreTitles":
                        LiveStatusStore.Settings = LiveStatusStore.Settings with { BrowserStoreTitles = value == "true" };
                        break;
                    case "idleThresholdSeconds":
                        if (int.TryParse(value, out var secs))
                            LiveStatusStore.Settings = LiveStatusStore.Settings with
                            {
                                IdleThresholdSeconds = secs
                            };
                        break;
                    case "theme":
                        LiveStatusStore.Settings = LiveStatusStore.Settings with
                        {
                            Theme = value
                        };
                        break;
                    case "timelineGrouped":
                        LiveStatusStore.Settings = LiveStatusStore.Settings with
                        {
                            TimelineGrouped = value == "true"
                        };
                        break;
                    case "autoStart":
                        LiveStatusStore.Settings = LiveStatusStore.Settings with { AutoStart = value == "true" };
                        break;
                    case "retentionDays":
                        if (int.TryParse(value, out var days))
                            LiveStatusStore.Settings = LiveStatusStore.Settings with
                            {
                                RetentionDays = days
                            };
                        break;
                    case "showTitles":
                        LiveStatusStore.Settings = LiveStatusStore.Settings with { ShowTitles = value == "true" };
                        break;
                    case "breakReminder":
                        LiveStatusStore.Settings = LiveStatusStore.Settings with { BreakReminder = value == "true" };
                        break;
                    case "breakIntervalMinutes":
                        if (int.TryParse(value, out var bim))
                            LiveStatusStore.Settings = LiveStatusStore.Settings with { BreakIntervalMinutes = bim };
                        break;
                    case "focusMode":
                        LiveStatusStore.Settings = LiveStatusStore.Settings with { FocusMode = value == "true" };
                        break;
                    case "focusBlocklist":
                        // Handled by Program.cs saveSetting callback
                        break;
                    case "blockAction":
                        // Handled by Program.cs saveSetting callback
                        break;
                    case "blockNotifyIntervalSeconds":
                        if (int.TryParse(value, out var blockNotifyIntervalSeconds))
                            LiveStatusStore.Settings = LiveStatusStore.Settings with { BlockNotifyIntervalSeconds = blockNotifyIntervalSeconds };
                        break;
                    case "blockNotifyPosition":
                        LiveStatusStore.Settings = LiveStatusStore.Settings with { BlockNotifyPosition = value };
                        break;
                    case "blockMediaLayout":
                        LiveStatusStore.Settings = LiveStatusStore.Settings with { BlockMediaLayout = value };
                        break;
                    case "timeFormat":
                        LiveStatusStore.Settings = LiveStatusStore.Settings with { TimeFormat = value };
                        break;
                    case "showSeconds":
                        LiveStatusStore.Settings = LiveStatusStore.Settings with { ShowSeconds = value == "true" };
                        break;
                    case "pollIntervalSeconds":
                        if (int.TryParse(value, out var pis))
                            LiveStatusStore.Settings = LiveStatusStore.Settings with { PollIntervalSeconds = pis };
                        break;
                    case "defaultView":
                        LiveStatusStore.Settings = LiveStatusStore.Settings with { DefaultView = value };
                        break;
                    case "density":
                        LiveStatusStore.Settings = LiveStatusStore.Settings with { Density = value };
                        break;
                    case "motionEnabled":
                        LiveStatusStore.Settings = LiveStatusStore.Settings with { MotionEnabled = value == "true" };
                        break;
                    case "timelineMinSegmentSeconds":
                        if (int.TryParse(value, out var tmss))
                            LiveStatusStore.Settings = LiveStatusStore.Settings with { TimelineMinSegmentSeconds = tmss };
                        break;
                    case "heatmapDays":
                        if (int.TryParse(value, out var hd))
                            LiveStatusStore.Settings = LiveStatusStore.Settings with { HeatmapDays = hd };
                        break;
                }
            }

            if (normalizedSettings.Any(item => item.Name is "ignoredApps" or "ignoredDomains" or "hiddenTitleApps" or "titleRedactionPatterns" or "pauseUntil"))
            {
                _browserTracker?.Reset(); _mediaTracker?.Reset();
                var since = DateTimeOffset.UtcNow.ToString("o");
                saveSetting?.Invoke("collection_since", since);
                LiveStatusStore.Settings = LiveStatusStore.Settings with { CollectionSince = since };
            }
            if (normalizedSettings.Any(item => item.Name == "retentionDays")) analytics.Invalidate();

            ctx.Response.StatusCode = 200;
            ctx.Response.ContentType = "application/json";
            await ctx.Response.WriteAsync("{\"ok\":true}");
        });

        app.MapPost("/api/privacy/delete-all", async (HttpContext ctx) =>
        {
            if (clearActivityData is null)
            {
                ctx.Response.StatusCode = StatusCodes.Status501NotImplemented;
                return;
            }
            _browserTracker?.Reset();
            _mediaTracker?.Reset();
            clearActivityData();
            var since = DateTimeOffset.UtcNow.ToString("o");
            saveSetting?.Invoke("collection_since", since);
            LiveStatusStore.Settings = LiveStatusStore.Settings with { CollectionSince = since };
            analytics.Invalidate();
            ctx.Response.ContentType = "application/json";
            await ctx.Response.WriteAsync("{\"ok\":true}");
        });

        app.MapGet("/api/rules", async (HttpContext ctx) =>
        {
            using var conn = new Microsoft.Data.Sqlite.SqliteConnection($"Data Source={dbPath}");
            await conn.OpenAsync();
            using var cmd = conn.CreateCommand();
            cmd.CommandText = "SELECT exe_pattern, category, rule_type, target, priority, id FROM custom_rules ORDER BY priority, id";
            using var reader = await cmd.ExecuteReaderAsync();
            using var arr = new System.Text.Json.Utf8JsonWriter(ctx.Response.BodyWriter);
            arr.WriteStartArray();
            while (await reader.ReadAsync())
            {
                arr.WriteStartObject();
                arr.WriteString("pattern", reader.GetString(0));
                arr.WriteString("category", reader.GetString(1));
                arr.WriteString("ruleType", reader.IsDBNull(2) ? "substring" : reader.GetString(2));
                arr.WriteString("target", reader.IsDBNull(3) ? "exe" : reader.GetString(3));
                arr.WriteNumber("priority", reader.IsDBNull(4) ? 0 : reader.GetInt32(4));
                arr.WriteNumber("id", reader.GetInt32(5));
                arr.WriteEndObject();
            }
            arr.WriteEndArray();
            await arr.FlushAsync();
            ctx.Response.StatusCode = 200;
            ctx.Response.ContentType = "application/json";
        });

        app.MapPost("/api/rules", async (HttpContext ctx) =>
        {
            if (ctx.Request.ContentLength is > 64 * 1024)
            {
                ctx.Response.StatusCode = StatusCodes.Status413PayloadTooLarge;
                return;
            }
            using var sr = new System.IO.StreamReader(ctx.Request.Body);
            var body = await sr.ReadToEndAsync();
            using var doc = System.Text.Json.JsonDocument.Parse(body);
            var pattern = doc.RootElement.GetProperty("pattern").GetString() ?? "";
            var category = doc.RootElement.GetProperty("category").GetString() ?? "other";
            var ruleType = doc.RootElement.TryGetProperty("ruleType", out var rt) ? rt.GetString() ?? "substring" : "substring";
            var target = doc.RootElement.TryGetProperty("target", out var tg) ? tg.GetString() ?? "exe" : "exe";
            var priority = doc.RootElement.TryGetProperty("priority", out var pr) && pr.TryGetInt32(out var pv) ? pv : 0;

            if (pattern.Length is < 1 or > 512 || category.Length is < 1 or > 64 ||
                ruleType is not ("substring" or "glob" or "regex") ||
                target is not ("exe" or "title" or "domain") || priority is < 0 or > 10000)
            {
                ctx.Response.StatusCode = 400;
                await ctx.Response.WriteAsync("{\"error\":\"Invalid categorization rule\"}");
                return;
            }
            if (ruleType == "regex")
            {
                try { _ = new Regex(pattern, RegexOptions.IgnoreCase, TimeSpan.FromMilliseconds(50)); }
                catch (ArgumentException)
                {
                    ctx.Response.StatusCode = 400;
                    await ctx.Response.WriteAsync("{\"error\":\"Invalid regular expression\"}");
                    return;
                }
            }

            using var conn = new Microsoft.Data.Sqlite.SqliteConnection($"Data Source={dbPath}");
            await conn.OpenAsync();

            // If updating an existing rule, preserve its id
            var existingId = 0;
            using (var findCmd = conn.CreateCommand())
            {
                findCmd.CommandText = "SELECT id FROM custom_rules WHERE exe_pattern = $pattern";
                findCmd.Parameters.AddWithValue("$pattern", pattern);
                var res = await findCmd.ExecuteScalarAsync();
                if (res is not null) existingId = (int)(long)res;
            }

            if (existingId > 0)
            {
                using var updCmd = conn.CreateCommand();
                updCmd.CommandText = "UPDATE custom_rules SET category=$cat, rule_type=$rt, target=$tg, priority=$pri WHERE id=$id";
                updCmd.Parameters.AddWithValue("$cat", category);
                updCmd.Parameters.AddWithValue("$rt", ruleType);
                updCmd.Parameters.AddWithValue("$tg", target);
                updCmd.Parameters.AddWithValue("$pri", priority);
                updCmd.Parameters.AddWithValue("$id", existingId);
                await updCmd.ExecuteNonQueryAsync();
            }
            else
            {
                using var insCmd = conn.CreateCommand();
                insCmd.CommandText = "INSERT INTO custom_rules (exe_pattern, category, rule_type, target, priority) VALUES ($pattern, $cat, $rt, $tg, $pri)";
                insCmd.Parameters.AddWithValue("$pattern", pattern);
                insCmd.Parameters.AddWithValue("$cat", category);
                insCmd.Parameters.AddWithValue("$rt", ruleType);
                insCmd.Parameters.AddWithValue("$tg", target);
                insCmd.Parameters.AddWithValue("$pri", priority);
                await insCmd.ExecuteNonQueryAsync();
            }

            upsertRule?.Invoke(pattern, category, ruleType, target, priority);

            // Use the live classifier so substring, glob, regex and title/domain
            // rules have the same meaning for old uncategorized data as new data.
            if (classify is not null)
            {
                foreach (var table in new[] { "app_events", "browser_events" })
                {
                    using var read = conn.CreateCommand();
                    read.CommandText = table == "app_events"
                        ? "SELECT id,exe_name,window_title,'' FROM app_events WHERE category IS NULL OR category='other'"
                        : "SELECT id,'',title,domain FROM browser_events WHERE category IS NULL OR category='other'";
                    var updates = new List<(long Id, string Category)>();
                    using (var rows = await read.ExecuteReaderAsync())
                        while (await rows.ReadAsync())
                        {
                            var cat = classify(rows.GetString(1), rows.IsDBNull(2) ? null : rows.GetString(2), rows.GetString(3));
                            if (cat != "other") updates.Add((rows.GetInt64(0), cat));
                        }
                    using var transaction = conn.BeginTransaction();
                    foreach (var item in updates)
                    {
                        using var update = conn.CreateCommand();
                        update.CommandText = $"UPDATE {table} SET category=$cat WHERE id=$id";
                        update.Parameters.AddWithValue("$cat", item.Category);
                        update.Parameters.AddWithValue("$id", item.Id);
                        await update.ExecuteNonQueryAsync();
                    }
                    transaction.Commit();
                }
            }
            else if (ruleType == "substring" && target == "exe")
            using (var bfCmd = conn.CreateCommand())
            {
                bfCmd.CommandText = """
                    UPDATE app_events SET category = $cat
                    WHERE (category = 'other' OR category IS NULL)
                      AND session_state = 'active'
                      AND instr(lower(exe_name), lower($pattern)) > 0
                    """;
                bfCmd.Parameters.AddWithValue("$cat", category);
                bfCmd.Parameters.AddWithValue("$pattern", pattern);
                await bfCmd.ExecuteNonQueryAsync();
            }
            analytics.Invalidate();

            ctx.Response.StatusCode = 200;
            ctx.Response.ContentType = "application/json";
            await ctx.Response.WriteAsync("{\"ok\":true}");
        });

        app.MapDelete("/api/rules/{pattern}", async (HttpContext ctx) =>
        {
            var pattern = ctx.Request.RouteValues["pattern"] as string ?? "";

            using var conn = new Microsoft.Data.Sqlite.SqliteConnection($"Data Source={dbPath}");
            await conn.OpenAsync();
            using var cmd = conn.CreateCommand();
            cmd.CommandText = "DELETE FROM custom_rules WHERE exe_pattern = $pattern";
            cmd.Parameters.AddWithValue("$pattern", pattern);
            await cmd.ExecuteNonQueryAsync();

            deleteRule?.Invoke(pattern);
            analytics.Invalidate();

            ctx.Response.StatusCode = 200;
            ctx.Response.ContentType = "application/json";
            await ctx.Response.WriteAsync("{\"ok\":true}");
        });

        app.MapPut("/api/rules/reorder", async (HttpContext ctx) =>
        {
            using var sr = new System.IO.StreamReader(ctx.Request.Body);
            var body = await sr.ReadToEndAsync();
            using var doc = System.Text.Json.JsonDocument.Parse(body);
            var root = doc.RootElement;
            if (root.TryGetProperty("ids", out var arr))
            {
                using var conn = new Microsoft.Data.Sqlite.SqliteConnection($"Data Source={dbPath}");
                await conn.OpenAsync();
                var idx = 0;
                foreach (var el in arr.EnumerateArray())
                {
                    if (el.TryGetInt32(out var id))
                    {
                        using var cmd = conn.CreateCommand();
                        cmd.CommandText = "UPDATE custom_rules SET priority = $pri WHERE id = $id";
                        cmd.Parameters.AddWithValue("$pri", idx++);
                        cmd.Parameters.AddWithValue("$id", id);
                        await cmd.ExecuteNonQueryAsync();
                        using var rule = conn.CreateCommand();
                        rule.CommandText = "SELECT exe_pattern,category,rule_type,target,priority FROM custom_rules WHERE id=$id";
                        rule.Parameters.AddWithValue("$id", id);
                        using var row = await rule.ExecuteReaderAsync();
                        if (await row.ReadAsync()) upsertRule?.Invoke(row.GetString(0), row.GetString(1), row.GetString(2), row.GetString(3), row.GetInt32(4));
                    }
                }
            }
            analytics.Invalidate();
            ctx.Response.StatusCode = 200;
            ctx.Response.ContentType = "application/json";
            await ctx.Response.WriteAsync("{\"ok\":true}");
        });

        app.MapGet("/api/uncategorized", async (HttpContext ctx) =>
        {
            using var conn = new Microsoft.Data.Sqlite.SqliteConnection($"Data Source={dbPath}");
            await conn.OpenAsync();
            using var cmd = conn.CreateCommand();
            cmd.CommandText = """
                SELECT exe_name,
                       COALESCE(SUM(
                           MAX(0, MIN(julianday(COALESCE(end_time, $now)), julianday($now)) - MAX(julianday(start_time), julianday($today))) * 86400
                       ), 0) AS secs
                FROM app_events
                WHERE (category = 'other' OR category IS NULL)
                  AND session_state = 'active'
                  AND julianday(start_time) < julianday($now) AND julianday(COALESCE(end_time, $now)) > julianday($today)
                GROUP BY exe_name
                HAVING secs > 60
                ORDER BY secs DESC
                LIMIT 30
                """;
            cmd.Parameters.AddWithValue("$now", DateTime.UtcNow.ToString("o"));
            cmd.Parameters.AddWithValue("$today", DateTime.Today.ToUniversalTime().ToString("o"));

            ctx.Response.ContentType = "application/json";
            using var w = new System.Text.Json.Utf8JsonWriter(ctx.Response.BodyWriter);
            w.WriteStartArray();
            using var r = await cmd.ExecuteReaderAsync();
            while (await r.ReadAsync())
            {
                w.WriteStartObject();
                w.WriteString("exe", r.GetString(0));
                w.WriteNumber("seconds", Convert.ToInt32(r["secs"]));
                w.WriteEndObject();
            }
            w.WriteEndArray();
            await w.FlushAsync();
            ctx.Response.StatusCode = 200;
        });

        app.MapGet("/api/goals", async (HttpContext ctx) =>
        {
            using var conn = new Microsoft.Data.Sqlite.SqliteConnection($"Data Source={dbPath}");
            await conn.OpenAsync();
            using var cmd = conn.CreateCommand();
            cmd.CommandText = "SELECT id, goal_type, target, threshold_minutes, notify_at, enabled, COALESCE(last_notified,'') FROM goals ORDER BY id";
            using var r = await cmd.ExecuteReaderAsync();
            using var arr = new System.Text.Json.Utf8JsonWriter(ctx.Response.BodyWriter);
            arr.WriteStartArray();
            while (await r.ReadAsync())
            {
                arr.WriteStartObject();
                arr.WriteNumber("id", r.GetInt32(0));
                arr.WriteString("goalType", r.GetString(1));
                arr.WriteString("target", r.GetString(2));
                arr.WriteNumber("thresholdMinutes", r.GetInt32(3));
                arr.WriteNumber("notifyAt", r.GetInt32(4));
                arr.WriteBoolean("enabled", r.GetInt32(5) != 0);
                arr.WriteString("lastNotified", r.GetString(6));
                arr.WriteEndObject();
            }
            arr.WriteEndArray();
            await arr.FlushAsync();
            ctx.Response.StatusCode = 200;
            ctx.Response.ContentType = "application/json";
        });

        app.MapPost("/api/goals", async (HttpContext ctx) =>
        {
            using var sr = new System.IO.StreamReader(ctx.Request.Body);
            var body = await sr.ReadToEndAsync();
            using var doc = System.Text.Json.JsonDocument.Parse(body);
            var r = doc.RootElement;
            var goalType = r.TryGetProperty("goalType", out var gt) ? gt.GetString() ?? "max_time" : "max_time";
            var target = r.TryGetProperty("target", out var tg) ? tg.GetString() ?? "" : "";
            var minutes = r.TryGetProperty("thresholdMinutes", out var tm) && tm.TryGetInt32(out var m) ? m : 60;
            var notifyAt = r.TryGetProperty("notifyAt", out var na) && na.TryGetInt32(out var n) ? n : 80;

            using var conn = new Microsoft.Data.Sqlite.SqliteConnection($"Data Source={dbPath}");
            await conn.OpenAsync();
            using var cmd = conn.CreateCommand();
            cmd.CommandText = "INSERT INTO goals (goal_type, target, threshold_minutes, notify_at) VALUES ($gt, $tgt, $min, $na)";
            cmd.Parameters.AddWithValue("$gt", goalType);
            cmd.Parameters.AddWithValue("$tgt", target);
            cmd.Parameters.AddWithValue("$min", minutes);
            cmd.Parameters.AddWithValue("$na", notifyAt);
            await cmd.ExecuteNonQueryAsync();
            ctx.Response.StatusCode = 200;
            ctx.Response.ContentType = "application/json";
            await ctx.Response.WriteAsync("{\"ok\":true}");
        });

        app.MapDelete("/api/goals/{id}", async (HttpContext ctx) =>
        {
            if (!int.TryParse(ctx.Request.RouteValues["id"] as string, out var id))
            { ctx.Response.StatusCode = 400; return; }
            using var conn = new Microsoft.Data.Sqlite.SqliteConnection($"Data Source={dbPath}");
            await conn.OpenAsync();
            using var cmd = conn.CreateCommand();
            cmd.CommandText = "DELETE FROM goals WHERE id = $id";
            cmd.Parameters.AddWithValue("$id", id);
            await cmd.ExecuteNonQueryAsync();
            ctx.Response.StatusCode = 200;
            ctx.Response.ContentType = "application/json";
            await ctx.Response.WriteAsync("{\"ok\":true}");
        });

        app.MapGet("/api/builtin-rules", async (HttpContext ctx) =>
        {
            using var arr = new System.Text.Json.Utf8JsonWriter(ctx.Response.BodyWriter);
            arr.WriteStartObject();
            arr.WritePropertyName("exeRules");
            arr.WriteStartObject();
            arr.WriteString("code.exe", "development"); arr.WriteString("devenv.exe", "development"); arr.WriteString("cursor.exe", "development");
            arr.WriteString("windsurf.exe", "development"); arr.WriteString("notepad++.exe", "development"); arr.WriteString("git-bash.exe", "development");
            arr.WriteString("powershell.exe", "development"); arr.WriteString("cmd.exe", "development"); arr.WriteString("windowsTerminal.exe", "development");
            arr.WriteString("slack.exe", "communication"); arr.WriteString("discord.exe", "communication"); arr.WriteString("teams.exe", "communication");
            arr.WriteString("zoom.exe", "communication"); arr.WriteString("outlook.exe", "communication");
            arr.WriteString("chrome.exe", "browsing"); arr.WriteString("msedge.exe", "browsing"); arr.WriteString("firefox.exe", "browsing");
            arr.WriteString("zen.exe", "browsing"); arr.WriteString("brave.exe", "browsing");
            arr.WriteString("winword.exe", "documents"); arr.WriteString("excel.exe", "documents"); arr.WriteString("powerpnt.exe", "documents");
            arr.WriteString("notion.exe", "documents"); arr.WriteString("obsidian.exe", "documents");
            arr.WriteString("spotify.exe", "media"); arr.WriteString("vlc.exe", "media"); arr.WriteString("mpc-hc.exe", "media"); arr.WriteString("wmplayer.exe", "media");
            arr.WriteString("TimeLens.TrayApp.exe", "system"); arr.WriteString("ShellExperienceHost.exe", "system"); arr.WriteString("explorer.exe", "system");
            arr.WriteString("OpenCode.exe", "development");
            arr.WriteString("figma.exe", "design"); arr.WriteString("unrealeditor.exe", "development"); arr.WriteString("godot.exe", "development"); arr.WriteString("unity.exe", "development");
            arr.WriteString("chatgpt.exe", "development"); arr.WriteString("claude.exe", "development");
            arr.WriteString("r5apex_dx12.exe", "gaming"); arr.WriteString("r5apex.exe", "gaming"); arr.WriteString("valorant.exe", "gaming"); arr.WriteString("gta5.exe", "gaming");
            arr.WriteString("steam.exe", "gaming"); arr.WriteString("steamwebhelper.exe", "gaming"); arr.WriteString("epicgameslauncher.exe", "gaming"); arr.WriteString("ubisoftconnect.exe", "gaming");
            arr.WriteString("armourycrate.exe", "utilities"); arr.WriteString("nvidia overlay.exe", "utilities"); arr.WriteString("nvidia app.exe", "utilities");
            arr.WriteString("onedrive.exe", "work"); arr.WriteString("dropbox.exe", "work"); arr.WriteString("snippingtool.exe", "utilities"); arr.WriteString("photos.exe", "utilities");
            arr.WriteEndObject();
            arr.WritePropertyName("domainRules");
            arr.WriteStartObject();
            arr.WriteString("github.com", "development"); arr.WriteString("gitlab.com", "development");
            arr.WriteString("stackoverflow.com", "development"); arr.WriteString("youtube.com", "media");
            arr.WriteString("netflix.com", "media"); arr.WriteString("spotify.com", "media"); arr.WriteString("twitch.tv", "media");
            arr.WriteString("slack.com", "communication"); arr.WriteString("discord.com", "communication");
            arr.WriteString("teams.microsoft.com", "communication"); arr.WriteString("zoom.us", "communication");
            arr.WriteString("reddit.com", "social"); arr.WriteString("twitter.com", "social"); arr.WriteString("x.com", "social");
            arr.WriteString("linkedin.com", "social"); arr.WriteString("instagram.com", "social"); arr.WriteString("facebook.com", "social");
            arr.WriteEndObject();
            arr.WriteEndObject();
            await arr.FlushAsync();
            ctx.Response.StatusCode = 200;
            ctx.Response.ContentType = "application/json";
        });

        _browserTracker = new BrowserTrackingService(dbPath);
        _mediaTracker = new MediaTrackingService(dbPath);

        app.MapPost("/api/browser-event", async (HttpContext ctx) =>
        {
            var evt = await ctx.Request.ReadFromJsonAsync<BrowserEventDto>(AppJsonContext.Default.BrowserEventDto);
            if (evt is null)
            {
                ctx.Response.StatusCode = 400;
                ctx.Response.ContentType = "application/json";
                return;
            }

            // Focus mode block check — runs regardless of TrackBrowser setting
            var browserBlock = BrowserBlockResponse(evt.Domain);
            if (browserBlock.Action != "none" && browserBlock.Presentation is not null)
            {
                if (recordBlockAttempt is not null)
                    recordBlockAttempt(browserBlock.Presentation.Target, browserBlock.Action);
                else
                    LiveStatusStore.PendingBrowserBlock = new(browserBlock.Presentation.Target, browserBlock.Action);
            }

            if (!LiveStatusStore.Settings.TrackBrowser)
            {
                ctx.Response.StatusCode = 200;
                ctx.Response.ContentType = "application/json";
                await ctx.Response.WriteAsJsonAsync(browserBlock, AppJsonContext.Default.BrowserBlockResponseDto);
                return;
            }

            _browserTracker.Observe(evt);

            ctx.Response.StatusCode = 200;
            ctx.Response.ContentType = "application/json";
            await ctx.Response.WriteAsJsonAsync(browserBlock, AppJsonContext.Default.BrowserBlockResponseDto);
        });

        app.MapPost("/api/block/protection/options", async (HttpContext ctx) =>
        {
            using var doc = await System.Text.Json.JsonDocument.ParseAsync(ctx.Request.Body);
            var password = doc.RootElement.TryGetProperty("password", out var passwordProp) ? passwordProp.GetString() ?? "" : "";
            var scope = doc.RootElement.TryGetProperty("scope", out var scopeProp) ? scopeProp.GetString() ?? "" : "";
            var protectExit = doc.RootElement.TryGetProperty("protectExit", out var exitProp) && exitProp.ValueKind == System.Text.Json.JsonValueKind.True;
            if (scope is not ("strict" or "all"))
            {
                ctx.Response.StatusCode = 400;
                await ctx.Response.WriteAsync("{\"error\":\"Invalid protection scope\"}");
                return;
            }
            if (BlockProtectionService.TryUnlock(dbPath, password, out var retryAfter) is null)
            {
                ctx.Response.StatusCode = retryAfter > 0 ? 429 : 401;
                await ctx.Response.WriteAsync(retryAfter > 0 ? $"{{\"error\":\"Too many attempts. Try again in {retryAfter} seconds\"}}" : "{\"error\":\"Current password is incorrect\"}");
                return;
            }
            saveSetting?.Invoke("block_protection_scope", scope);
            saveSetting?.Invoke("block_exit_protection", protectExit ? "true" : "false");
            LiveStatusStore.Settings = LiveStatusStore.Settings with { BlockProtectionScope = scope, BlockExitProtection = protectExit };
            ctx.Response.ContentType = "application/json";
            await ctx.Response.WriteAsync("{\"ok\":true}");
        });

        app.MapGet("/api/browser-block-state", async (HttpContext ctx) =>
        {
            var domain = ctx.Request.Query["domain"].FirstOrDefault();
            ctx.Response.ContentType = "application/json";
            await ctx.Response.WriteAsJsonAsync(BrowserBlockResponse(domain), AppJsonContext.Default.BrowserBlockResponseDto);
        });

        app.MapPost("/api/browser-input", async (HttpContext ctx) =>
        {
            var input = await ctx.Request.ReadFromJsonAsync<BrowserInputDto>(AppJsonContext.Default.BrowserInputDto);
            var accepted = input is not null && _browserTracker.RecordInput(input);
            ctx.Response.ContentType = "application/json";
            await ctx.Response.WriteAsync(accepted ? "{\"accepted\":true}" : "{\"accepted\":false}");
        });

        app.MapPost("/api/media-state", async (HttpContext ctx) =>
        {
            var state = await ctx.Request.ReadFromJsonAsync<MediaStateDto>(AppJsonContext.Default.MediaStateDto);
            var accepted = state is not null && _mediaTracker.Observe(state);
            ctx.Response.ContentType = "application/json";
            await ctx.Response.WriteAsync(accepted ? "{\"accepted\":true}" : "{\"accepted\":false}");
        });

        app.MapPost("/api/browser-leave", async (HttpContext ctx) =>
        {
            using var doc = await System.Text.Json.JsonDocument.ParseAsync(ctx.Request.Body);
            var root = doc.RootElement;
            var tabId = root.TryGetProperty("tabId", out var tab) && tab.TryGetInt32(out var id) ? id : 0;
            var browser = root.TryGetProperty("browser", out var b) ? b.GetString() ?? "" : "";
            _browserTracker.Leave(browser, tabId);
            await ctx.Response.WriteAsync("{\"ok\":true}");
        });

        app.MapPost("/api/browser-heartbeat", async (HttpContext ctx) =>
        {
            var evt = await ctx.Request.ReadFromJsonAsync<BrowserEventDto>(AppJsonContext.Default.BrowserEventDto);
            if (evt is null) { ctx.Response.StatusCode = 400; return; }
            _browserTracker.Observe(evt);
            await ctx.Response.WriteAsync("{\"ok\":true}");
        });

        app.MapPost("/api/audible-status", async (HttpContext ctx) =>
        {
            using var sr = new System.IO.StreamReader(ctx.Request.Body);
            var body = await sr.ReadToEndAsync();
            using var doc = System.Text.Json.JsonDocument.Parse(body);
            var audible = doc.RootElement.GetProperty("audible").GetBoolean();
            var browser = doc.RootElement.GetProperty("browser").GetString() ?? "browser";
            if (BrowserTrackingService.MatchesForeground(browser, LiveStatusStore.CurrentApp))
                LiveStatusStore.AudibleTab = audible ? browser : null;
            ctx.Response.StatusCode = 200;
            ctx.Response.ContentType = "application/json";
            await ctx.Response.WriteAsync("{\"ok\":true}");
        });

        app.MapPost("/api/extension-heartbeat", (HttpContext ctx) =>
        {
            var now = DateTime.UtcNow;
            LiveStatusStore.LastExtensionHeartbeat = now;
            LiveStatusStore.LastExtensionBrowser = ctx.Request.Query["browser"].FirstOrDefault() ?? "unknown";
            LiveStatusStore.LastExtensionVersion = ctx.Request.Query["version"].FirstOrDefault() ?? "unknown";
            var priorTicks = Interlocked.Read(ref _lastExtensionStatusPersistTicks);
            if (priorTicks == 0 || now.Ticks - priorTicks >= TimeSpan.FromMinutes(2).Ticks)
            {
                Interlocked.Exchange(ref _lastExtensionStatusPersistTicks, now.Ticks);
                saveSetting?.Invoke("extension_last_seen", now.ToString("o"));
                saveSetting?.Invoke("extension_last_browser", LiveStatusStore.LastExtensionBrowser);
                saveSetting?.Invoke("extension_last_version", LiveStatusStore.LastExtensionVersion);
            }
            ctx.Response.StatusCode = 200;
            return Task.CompletedTask;
        });

        app.MapGet("/api/extension-status", async (HttpContext ctx) =>
        {
            if (LiveStatusStore.LastExtensionHeartbeat == DateTime.MinValue)
            {
                using var statusConn = new Microsoft.Data.Sqlite.SqliteConnection($"Data Source={dbPath}");
                await statusConn.OpenAsync();
                using var statusCmd = statusConn.CreateCommand();
                statusCmd.CommandText = "SELECT key,value FROM settings WHERE key IN ('extension_last_seen','extension_last_browser','extension_last_version')";
                using var statusReader = await statusCmd.ExecuteReaderAsync();
                while (await statusReader.ReadAsync())
                {
                    var key = statusReader.GetString(0); var value = statusReader.GetString(1);
                    if (key == "extension_last_seen" && DateTime.TryParse(value, null, DateTimeStyles.RoundtripKind, out var seen))
                        LiveStatusStore.LastExtensionHeartbeat = seen.ToUniversalTime();
                    else if (key == "extension_last_browser") LiveStatusStore.LastExtensionBrowser = value;
                    else if (key == "extension_last_version") LiveStatusStore.LastExtensionVersion = value;
                }
            }
            var ageSeconds = LiveStatusStore.LastExtensionHeartbeat == DateTime.MinValue
                ? -1
                : Math.Max(0, (int)(DateTime.UtcNow - LiveStatusStore.LastExtensionHeartbeat).TotalSeconds);
            var compatible = PrivacyPolicy.SupportsCompanionPrivacy(LiveStatusStore.LastExtensionVersion);
            double focusedBrowserSeconds = 0;
            double attributedSeconds = 0;
            double diagnosticWindowSeconds = 0;
            if (!string.Equals(ctx.Request.Query["light"].FirstOrDefault(), "true", StringComparison.OrdinalIgnoreCase))
            {
                var localStart = DateTime.SpecifyKind(DateTime.Now.Date, DateTimeKind.Local).ToUniversalTime();
                var nowUtc = DateTime.UtcNow;
                using var coverageConn = new Microsoft.Data.Sqlite.SqliteConnection($"Data Source={dbPath}");
                await coverageConn.OpenAsync();
                using var windowCmd = coverageConn.CreateCommand();
                windowCmd.CommandText = "SELECT MIN(start_time),MAX(end_time) FROM browser_events WHERE julianday(start_time)<julianday($end) AND julianday(end_time)>julianday($start)";
                windowCmd.Parameters.AddWithValue("$start", localStart.ToString("o"));
                windowCmd.Parameters.AddWithValue("$end", nowUtc.ToString("o"));
                using var windowReader = await windowCmd.ExecuteReaderAsync();
                if (await windowReader.ReadAsync() && !windowReader.IsDBNull(0) && !windowReader.IsDBNull(1) &&
                    DateTime.TryParse(windowReader.GetString(0), null, DateTimeStyles.RoundtripKind, out var firstObserved) &&
                    DateTime.TryParse(windowReader.GetString(1), null, DateTimeStyles.RoundtripKind, out var lastObserved))
                {
                    await windowReader.DisposeAsync();
                    var windowStart = firstObserved.ToUniversalTime() > localStart ? firstObserved.ToUniversalTime() : localStart;
                    var windowEnd = lastObserved.ToUniversalTime() < nowUtc ? lastObserved.ToUniversalTime() : nowUtc;
                    if (windowEnd > windowStart)
                    {
                        diagnosticWindowSeconds = (windowEnd - windowStart).TotalSeconds;
                        var foreground = await ActivityIntervalService.ReadExclusiveAsync(coverageConn, windowStart, windowEnd);
                        focusedBrowserSeconds = foreground.Where(x =>
                                BrowserTrackingService.MatchesForeground("firefox", x.ExeName) ||
                                BrowserTrackingService.MatchesForeground("chrome", x.ExeName) ||
                                BrowserTrackingService.MatchesForeground("edge", x.ExeName) ||
                                BrowserTrackingService.MatchesForeground("opera", x.ExeName))
                            .Sum(x => x.Seconds);
                        attributedSeconds = (await BrowserAnalyticsService.ReadAsync(coverageConn, windowStart, windowEnd))
                            .Sum(x => x.TotalSeconds);
                    }
                }
            }
            var coveragePercent = focusedBrowserSeconds < 1 ? 100 :
                Math.Clamp((int)Math.Round(attributedSeconds / focusedBrowserSeconds * 100), 0, 100);
            ctx.Response.ContentType = "application/json";
            await using var json = new System.Text.Json.Utf8JsonWriter(ctx.Response.BodyWriter);
            var paired = apiSecurity.HasPairedExtension;
            json.WriteStartObject();
            json.WriteBoolean("paired", paired);
            json.WriteNumber("pairedConnections", apiSecurity.PairedExtensionCount);
            json.WriteNumber("pairingRevision", apiSecurity.PairingRevision);
            json.WriteBoolean("connected", paired && ageSeconds >= 0 && ageSeconds <= 75);
            json.WriteNumber("ageSeconds", ageSeconds);
            json.WriteString("browser", LiveStatusStore.LastExtensionBrowser);
            json.WriteString("version", LiveStatusStore.LastExtensionVersion);
            json.WriteBoolean("compatible", compatible);
            json.WriteString("minimumVersion", "2.0.0");
            json.WriteNumber("focusedBrowserSeconds", (int)Math.Round(focusedBrowserSeconds));
            json.WriteNumber("attributedSeconds", (int)Math.Round(attributedSeconds));
            json.WriteNumber("missingSeconds", (int)Math.Round(Math.Max(0, focusedBrowserSeconds - attributedSeconds)));
            json.WriteNumber("diagnosticWindowSeconds", (int)Math.Round(diagnosticWindowSeconds));
            json.WriteNumber("coveragePercent", coveragePercent);
            json.WriteEndObject();
            await json.FlushAsync();
        });

        app.MapGet("/api/input-summary", async (HttpContext ctx) =>
        {
            var dateParam = ctx.Request.Query["date"].FirstOrDefault();
            if (!TryParseLocalDay(dateParam, out var queryDate))
            { ctx.Response.StatusCode = 400; return; }
            var localDate = queryDate.Date;
            var today = TimeZoneInfo.ConvertTimeToUtc(localDate);
            var tomorrow = TimeZoneInfo.ConvertTimeToUtc(localDate.AddDays(1));
            using var conn = new Microsoft.Data.Sqlite.SqliteConnection($"Data Source={dbPath}");
            await conn.OpenAsync();
            using var cmd = conn.CreateCommand();
            cmd.CommandText = "SELECT exe_name, COALESCE(SUM(keystroke_count),0), COALESCE(SUM(click_count),0) FROM input_activity WHERE timestamp >= $t0 AND timestamp < $t1 GROUP BY exe_name ORDER BY 2 DESC";
            cmd.Parameters.AddWithValue("$t0", today.ToString("o"));
            cmd.Parameters.AddWithValue("$t1", tomorrow.ToString("o"));
            using var arr = new System.Text.Json.Utf8JsonWriter(ctx.Response.BodyWriter);
            arr.WriteStartArray();
            using var r = await cmd.ExecuteReaderAsync();
            while (await r.ReadAsync()) { arr.WriteStartObject(); arr.WriteString("exeName", r.IsDBNull(0) ? "" : r.GetString(0)); arr.WriteNumber("keystrokes", r.IsDBNull(1) ? 0 : r.GetInt32(1)); arr.WriteNumber("clicks", r.IsDBNull(2) ? 0 : r.GetInt32(2)); arr.WriteEndObject(); }
            arr.WriteEndArray();
            await arr.FlushAsync();
            ctx.Response.StatusCode = 200;
            ctx.Response.ContentType = "application/json";
        });

        app.MapGet("/api/audio-summary", async (HttpContext ctx) =>
        {
            var dateParam = ctx.Request.Query["date"].FirstOrDefault();
            if (!TryParseLocalDay(dateParam, out var queryDate))
            { ctx.Response.StatusCode = 400; return; }
            var localDate = queryDate.Date;
            var today = TimeZoneInfo.ConvertTimeToUtc(localDate);
            var tomorrow = TimeZoneInfo.ConvertTimeToUtc(localDate.AddDays(1));
            using var conn = new Microsoft.Data.Sqlite.SqliteConnection($"Data Source={dbPath}");
            await conn.OpenAsync();
            var result = await MediaAnalyticsService.ReadNativeAsync(conn, today, tomorrow, DateTime.UtcNow);
            await ctx.Response.WriteAsJsonAsync(result, AppJsonContext.Default.AudioSessionDtoArray);
        });

        app.MapGet("/api/media-summary", async (HttpContext ctx) =>
        {
            if (!TryParseLocalDay(ctx.Request.Query["date"].FirstOrDefault(), out var local))
            { ctx.Response.StatusCode = 400; return; }
            var start = TimeZoneInfo.ConvertTimeToUtc(local.Date);
            var dayEnd = TimeZoneInfo.ConvertTimeToUtc(local.Date.AddDays(1));
            var end = local.Date == DateTime.Now.Date ? DateTime.UtcNow : dayEnd;
            using var conn = new Microsoft.Data.Sqlite.SqliteConnection($"Data Source={dbPath}");
            await conn.OpenAsync();
            var result = await MediaAnalyticsService.ReadWebAsync(conn, start, end);
            await ctx.Response.WriteAsJsonAsync(result, AppJsonContext.Default.WebMediaSummaryDto);
        });

        app.MapGet("/api/browser-summary", async (HttpContext ctx) =>
        {
            if (!TryParseLocalDay(ctx.Request.Query["date"].FirstOrDefault(), out var local))
            { ctx.Response.StatusCode = 400; return; }
            using var conn = new Microsoft.Data.Sqlite.SqliteConnection($"Data Source={dbPath}");
            await conn.OpenAsync();
            using var snapshot = conn.BeginTransaction(deferred: true);
            var sites = await BrowserAnalyticsService.ReadAsync(conn, local.ToUniversalTime(), local.AddDays(1).ToUniversalTime());
            await ctx.Response.WriteAsJsonAsync(sites, AppJsonContext.Default.BrowserEntryDtoArray);
        });

        app.MapGet("/api/browser-time-summary", async (HttpContext ctx) =>
        {
            if (!TryParseLocalDay(ctx.Request.Query["date"].FirstOrDefault(), out var local))
            { ctx.Response.StatusCode = 400; return; }
            using var conn = new Microsoft.Data.Sqlite.SqliteConnection($"Data Source={dbPath}");
            await conn.OpenAsync();
            using var snapshot = conn.BeginTransaction(deferred: true);
            var sites = await BrowserAnalyticsService.ReadAsync(conn, local.ToUniversalTime(), local.AddDays(1).ToUniversalTime());
            ctx.Response.ContentType = "application/json";
            using var json = new System.Text.Json.Utf8JsonWriter(ctx.Response.BodyWriter);
            json.WriteStartArray();
            foreach (var site in sites)
            {
                json.WriteStartObject(); json.WriteString("domain", site.Domain);
                json.WriteNumber("totalSeconds", Math.Round(site.TotalSeconds));
                json.WriteNumber("totalMinutes", site.TotalSeconds / 60);
                json.WriteEndObject();
            }
            json.WriteEndArray(); await json.FlushAsync();
        });

        app.MapGet("/api/browser-hourly", async (HttpContext ctx) =>
        {
            if (!TryParseLocalDay(ctx.Request.Query["date"].FirstOrDefault(), out var local))
            { ctx.Response.StatusCode = 400; return; }
            using var conn = new Microsoft.Data.Sqlite.SqliteConnection($"Data Source={dbPath}");
            await conn.OpenAsync();
            using var snapshot = conn.BeginTransaction(deferred: true);
            var seconds = new double[24];
            await BrowserAnalyticsService.ReadAsync(conn, local.ToUniversalTime(), local.AddDays(1).ToUniversalTime(), (start, end) =>
            {
                while (start < end)
                {
                    var wall = start.ToLocalTime();
                    var next = start.AddSeconds(3600 - wall.TimeOfDay.TotalSeconds % 3600);
                    if (next > end) next = end;
                    seconds[wall.Hour] += (next - start).TotalSeconds;
                    start = next;
                }
            });
            ctx.Response.ContentType = "application/json";
            using var json = new System.Text.Json.Utf8JsonWriter(ctx.Response.BodyWriter);
            json.WriteStartArray();
            for (var h = 0; h < 24; h++)
            {
                json.WriteStartObject(); json.WriteNumber("hour", h);
                json.WriteNumber("totalSeconds", seconds[h]); json.WriteEndObject();
            }
            json.WriteEndArray(); await json.FlushAsync();
        });

        app.MapGet("/api/browser-visits", async (HttpContext ctx) =>
        {
            if (!TryParseLocalDay(ctx.Request.Query["date"].FirstOrDefault(), out var local))
            { ctx.Response.StatusCode = 400; return; }
            using var conn = new Microsoft.Data.Sqlite.SqliteConnection($"Data Source={dbPath}");
            await conn.OpenAsync();
            using var snapshot = conn.BeginTransaction(deferred: true);
            var visits = await BrowserAnalyticsService.ReadVisitsAsync(conn, local.ToUniversalTime(), local.AddDays(1).ToUniversalTime());
            ctx.Response.ContentType = "application/json";
            using var json = new System.Text.Json.Utf8JsonWriter(ctx.Response.BodyWriter);
            json.WriteStartArray();
            foreach (var visit in visits)
            {
                json.WriteStartObject();
                json.WriteString("domain", visit.Domain); json.WriteString("url", visit.Url);
                json.WriteString("title", visit.Title); json.WriteString("browser", visit.Browser);
                json.WriteString("startedAt", visit.StartedAt); json.WriteString("endedAt", visit.EndedAt);
                json.WriteNumber("activeSeconds", Math.Round(visit.ActiveSeconds));
                json.WriteEndObject();
            }
            json.WriteEndArray(); await json.FlushAsync();
        });

        app.MapGet("/api/app-icon", async (HttpContext ctx) =>
        {
            var name = ctx.Request.Query["name"].FirstOrDefault();
            if (string.IsNullOrEmpty(name))
            {
                ctx.Response.StatusCode = 400;
                ctx.Response.ContentType = "application/json";
                await ctx.Response.WriteAsync("{\"error\":\"missing name\"}");
                return;
            }
            if (!name.EndsWith(".exe", StringComparison.OrdinalIgnoreCase))
                name += ".exe";

            var cacheKey = name.ToLowerInvariant();
            if (IconCache.TryGetValue(cacheKey, out var cached))
            {
                ctx.Response.ContentType = "image/png";
                ctx.Response.ContentLength = cached.Length;
                await ctx.Response.Body.WriteAsync(cached);
                return;
            }

            var exePath = FindExePath(name);
            if (exePath is null)
            {
                ctx.Response.StatusCode = 404;
                return;
            }

            try
            {
                using var icon = System.Drawing.Icon.ExtractAssociatedIcon(exePath);
                if (icon is null) { ctx.Response.StatusCode = 404; return; }
                using var ms = new MemoryStream();
                using var bmp = icon.ToBitmap();
                bmp.Save(ms, System.Drawing.Imaging.ImageFormat.Png);
                var png = ms.ToArray();
                IconCache[cacheKey] = png;
                ctx.Response.ContentType = "image/png";
                ctx.Response.ContentLength = png.Length;
                await ctx.Response.Body.WriteAsync(png);
            }
            catch
            {
                ctx.Response.StatusCode = 404;
            }
        });

        static string? FindExePath(string name)
        {
            var pathExts = new[] { "", ".exe", ".com", ".bat" };
            foreach (var ext in pathExts)
            {
                var withExt = name.EndsWith(ext, StringComparison.OrdinalIgnoreCase) ? name : name + ext;
                if (Path.IsPathRooted(withExt) && File.Exists(withExt)) return withExt;
            }

            // 1) Check running processes — most reliable for currently-running apps
            try
            {
                var procName = Path.GetFileNameWithoutExtension(name);
                foreach (var p in System.Diagnostics.Process.GetProcessesByName(procName))
                {
                    try
                    {
                        var path = p.MainModule?.FileName;
                        if (path is not null && File.Exists(path))
                        {
                            p.Dispose();
                            return path;
                        }
                    }
                    catch { }
                    p.Dispose();
                }
            }
            catch { }

            // 2) Search PATH
            foreach (var dir in (Environment.GetEnvironmentVariable("PATH") ?? "").Split(';', StringSplitOptions.RemoveEmptyEntries))
            {
                if (!Directory.Exists(dir)) continue;
                foreach (var ext in pathExts)
                {
                    var withExt = name.EndsWith(ext, StringComparison.OrdinalIgnoreCase) ? name : name + ext;
                    var path = Path.Combine(dir, withExt);
                    if (File.Exists(path)) return path;
                }
            }

            // 3) Search common install dirs (top-level + one sub-level)
            var searchDirs = new List<string>
            {
                Environment.GetFolderPath(Environment.SpecialFolder.Windows),
                Environment.GetFolderPath(Environment.SpecialFolder.System),
                Environment.GetFolderPath(Environment.SpecialFolder.ProgramFiles),
                Environment.GetFolderPath(Environment.SpecialFolder.ProgramFilesX86),
                Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData), "Programs"),
                Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.ApplicationData), "Programs"),
                Environment.GetFolderPath(Environment.SpecialFolder.CommonApplicationData),
            };

            foreach (var dir in searchDirs)
            {
                if (!Directory.Exists(dir)) continue;
                foreach (var ext in pathExts)
                {
                    var withExt = name.EndsWith(ext, StringComparison.OrdinalIgnoreCase) ? name : name + ext;
                    var path = Path.Combine(dir, withExt);
                    if (File.Exists(path)) return path;
                }
                // One level deep
                foreach (var sub in Directory.EnumerateDirectories(dir, "*", SearchOption.TopDirectoryOnly))
                {
                    foreach (var ext in pathExts)
                    {
                        var withExt = name.EndsWith(ext, StringComparison.OrdinalIgnoreCase) ? name : name + ext;
                        var path = Path.Combine(sub, withExt);
                        if (File.Exists(path)) return path;
                    }
                    // Two levels deep for common patterns like %ProgramFiles%\Microsoft VS Code\Code.exe
                    try
                    {
                        foreach (var sub2 in Directory.EnumerateDirectories(sub, "*", SearchOption.TopDirectoryOnly))
                        {
                            foreach (var ext in pathExts)
                            {
                                var withExt = name.EndsWith(ext, StringComparison.OrdinalIgnoreCase) ? name : name + ext;
                                var path = Path.Combine(sub2, withExt);
                                if (File.Exists(path)) return path;
                            }
                        }
                    }
                    catch { }
                }
            }

            return null;
        }

        app.MapGet("/api/running-processes", (HttpContext ctx) =>
        {
            var visibleApps = new HashSet<string>(StringComparer.OrdinalIgnoreCase);
            foreach (var process in System.Diagnostics.Process.GetProcesses())
            {
                using (process)
                {
                    try
                    {
                        if (process.MainWindowHandle == IntPtr.Zero ||
                            string.IsNullOrWhiteSpace(process.ProcessName) ||
                            !IsWindowVisible(process.MainWindowHandle) ||
                            InfrastructureExes.Contains(process.ProcessName))
                            continue;
                        visibleApps.Add(process.ProcessName + ".exe");
                    }
                    catch
                    {
                        // Processes can exit or become inaccessible while enumerating.
                    }
                }
            }
            var procs = visibleApps.OrderBy(name => name, StringComparer.OrdinalIgnoreCase).ToArray();
            ctx.Response.StatusCode = 200;
            ctx.Response.ContentType = "application/json";
            return ctx.Response.WriteAsJsonAsync(procs, AppJsonContext.Default.StringArray);
        });

        app.MapGet("/api/summary", async (HttpContext ctx) =>
        {
            try
            {
            var dateParam = ctx.Request.Query["date"].FirstOrDefault();
            DateTime? queryDate = null;
            if (dateParam is not null)
            {
                if (!TryParseLocalDay(dateParam, out var parsed))
                { ctx.Response.StatusCode = 400; return; }
                queryDate = parsed;
            }
            var svc = analytics;
            var result = await svc.GetDashboardAsync(queryDate);
            ctx.Response.StatusCode = 200;
            ctx.Response.ContentType = "application/json";
            await ctx.Response.WriteAsJsonAsync(result, AppJsonContext.Default.DashboardResponse);
            }
            catch (Exception ex)
            {
                WriteBoundedLog(Path.Combine(Path.GetDirectoryName(dbPath)!, "query_error.log"), $"{DateTime.UtcNow:o} summary: {ex}{Environment.NewLine}");
                ctx.Response.StatusCode = 500;
                ctx.Response.ContentType = "application/json";
                await ctx.Response.WriteAsync("{\"error\":\"The summary could not be calculated\"}");
            }
        });

        app.MapPost("/api/idle-reason", async (HttpContext ctx) =>
        {
            using var sr = new System.IO.StreamReader(ctx.Request.Body);
            var body = await sr.ReadToEndAsync();
            using var doc = System.Text.Json.JsonDocument.Parse(body);
            var reason = doc.RootElement.GetProperty("reason").GetString() ?? "";
            var startTime = doc.RootElement.GetProperty("startTime").GetString();

            if (startTime is not null)
            {
                using var conn = new Microsoft.Data.Sqlite.SqliteConnection($"Data Source={dbPath}");
                await conn.OpenAsync();
                using var cmd = conn.CreateCommand();
                cmd.CommandText = "UPDATE idle_spans SET idle_reason = $reason, reviewed=1 WHERE start_time = $start AND reviewed=0";
                cmd.Parameters.AddWithValue("$reason", reason);
                cmd.Parameters.AddWithValue("$start", startTime);
                await cmd.ExecuteNonQueryAsync();
            }

            LiveStatusStore.PendingIdleReturn = false;
            ctx.Response.StatusCode = 200;
            ctx.Response.ContentType = "application/json";
            await ctx.Response.WriteAsync("{\"ok\":true}");
        });

        app.MapGet("/extension-setup", (HttpContext ctx) =>
        {
            ctx.Response.Redirect("https://addons.mozilla.org/en-US/firefox/addon/timelens-tracker/", permanent: false);
            return Task.CompletedTask;
        });

        app.MapGet("/api/db-size", async (HttpContext ctx) =>
        {
            ctx.Response.ContentType = "application/json";
            ctx.Response.StatusCode = 200;
            var size = TotalStorageBytes(dbPath);
            await ctx.Response.WriteAsync($"{{\"sizeBytes\":{size}}}");
        });

        app.MapGet("/api/export", async (HttpContext ctx) =>
        {
            var format = ctx.Request.Query["format"].FirstOrDefault() ?? "csv";
            var range = ctx.Request.Query["range"].FirstOrDefault() ?? "today";
            if (format is not ("csv" or "json"))
            { ctx.Response.StatusCode = 400; return; }
            var today = DateTime.Today;
            DateTime localStart = today, localEnd = today.AddDays(1);
            switch (range)
            {
                case "today": localStart = today; localEnd = today.AddDays(1); break;
                case "30days": localStart = today.AddDays(-29); localEnd = today.AddDays(1); break;
                case "month":
                    var requestedMonth = ctx.Request.Query["month"].FirstOrDefault();
                    if (!string.IsNullOrEmpty(requestedMonth) && !DateTime.TryParseExact(requestedMonth, "yyyy-MM", CultureInfo.InvariantCulture, DateTimeStyles.None, out localStart))
                    { ctx.Response.StatusCode = 400; return; }
                    if (string.IsNullOrEmpty(requestedMonth)) localStart = new(today.Year, today.Month, 1);
                    localEnd = localStart.AddMonths(1); break;
                case "year":
                    var requestedYear = ctx.Request.Query["year"].FirstOrDefault();
                    var year = today.Year;
                    if (!string.IsNullOrEmpty(requestedYear) && (!int.TryParse(requestedYear, out year) || year is < 2000 or > 9998))
                    { ctx.Response.StatusCode = 400; return; }
                    localStart = new(year, 1, 1);
                    localEnd = localStart.AddYears(1); break;
                case "custom":
                    if (!TryParseLocalDay(ctx.Request.Query["start"].FirstOrDefault(), out localStart) ||
                        !TryParseLocalDay(ctx.Request.Query["end"].FirstOrDefault(), out var lastDay) || lastDay < localStart ||
                        (lastDay - localStart).TotalDays > 3660)
                    { ctx.Response.StatusCode = 400; await ctx.Response.WriteAsync("Invalid export date range"); return; }
                    localEnd = lastDay.AddDays(1); break;
                default:
                    if (!TryParseLocalDay(range, out localStart))
                    { ctx.Response.StatusCode = 400; return; }
                    localEnd = localStart.AddDays(1); break;
            }
            var rangeStart = localStart.ToUniversalTime();
            var rangeEnd = localEnd.ToUniversalTime();
            if (rangeEnd > DateTime.UtcNow) rangeEnd = DateTime.UtcNow;
            var label = range == "custom" ? $"{localStart:yyyy-MM-dd}-to-{localEnd.AddDays(-1):yyyy-MM-dd}" :
                range == "month" ? localStart.ToString("yyyy-MM") : range == "year" ? localStart.ToString("yyyy") : range;
            ctx.Response.ContentType = format == "json" ? "application/json" : "text/csv";
            ctx.Response.Headers.Append("Content-Disposition", $"attachment; filename=timelens-{label}.{format}");

            using var conn = new Microsoft.Data.Sqlite.SqliteConnection($"Data Source={dbPath}");
            await conn.OpenAsync();
            var segments = await ActivityIntervalService.ReadExclusiveAsync(conn, rangeStart, rangeEnd);
            var offlineRows = offline.ReadRange(rangeStart, rangeEnd);
            if (format == "json")
            {
                await using var json = new System.Text.Json.Utf8JsonWriter(ctx.Response.BodyWriter);
                json.WriteStartArray();
                foreach (var segment in segments)
                {
                    json.WriteStartObject();
                    json.WriteString("start", segment.StartUtc.ToString("o"));
                    json.WriteString("exe", segment.ExeName);
                    json.WriteString("title", segment.WindowTitle ?? "");
                    json.WriteString("category", segment.Category);
                    json.WriteString("state", "active");
                    json.WriteNumber("secs", (int)Math.Round(segment.Seconds));
                    json.WriteEndObject();
                }
                foreach (var entry in offlineRows)
                {
                    json.WriteStartObject();
                    json.WriteString("start", entry.StartTime);
                    json.WriteString("exe", "");
                    json.WriteString("title", entry.Notes);
                    json.WriteString("category", entry.Kind);
                    json.WriteString("state", "offline");
                    json.WriteString("project", entry.Project);
                    json.WriteNumber("secs", (int)Math.Round((DateTimeOffset.Parse(entry.EndTime) - DateTimeOffset.Parse(entry.StartTime)).TotalSeconds));
                    json.WriteEndObject();
                }
                json.WriteEndArray();
                await json.FlushAsync(ctx.RequestAborted);
            }
            else
            {
                await using var w = new System.IO.StreamWriter(ctx.Response.Body);
                await w.WriteLineAsync("start_time,exe_name,window_title,category,session_state,duration_secs,project");
                foreach (var segment in segments)
                {
                    await w.WriteLineAsync(
                        string.Join(",", CsvCell(segment.StartUtc.ToString("o")), CsvCell(segment.ExeName),
                            CsvCell(segment.WindowTitle ?? ""), CsvCell(segment.Category), CsvCell("active"),
                            ((int)Math.Round(segment.Seconds)).ToString(CultureInfo.InvariantCulture), CsvCell(segment.Project ?? "")));
                }
                foreach (var entry in offlineRows)
                    await w.WriteLineAsync(string.Join(",", CsvCell(entry.StartTime), CsvCell(""), CsvCell(entry.Notes), CsvCell(entry.Kind), CsvCell("offline"),
                        ((int)Math.Round((DateTimeOffset.Parse(entry.EndTime) - DateTimeOffset.Parse(entry.StartTime)).TotalSeconds)).ToString(CultureInfo.InvariantCulture), CsvCell(entry.Project)));
            }
        });

        app.MapPost("/api/block/enforce", async (HttpContext ctx) =>
        {
            using var doc = await System.Text.Json.JsonDocument.ParseAsync(ctx.Request.Body);
            var exe = doc.RootElement.TryGetProperty("exe", out var exeProp)
                ? BlockEntryHelper.NormalizeIdentifier(exeProp.GetString())
                : null;
            if (exe is null || !exe.EndsWith(".exe", StringComparison.OrdinalIgnoreCase))
            {
                ctx.Response.StatusCode = 400;
                await ctx.Response.WriteAsync("{\"error\":\"A valid executable is required\"}");
                return;
            }
            if (enforceBlock?.Invoke(exe) != true)
            {
                ctx.Response.StatusCode = 403;
                await ctx.Response.WriteAsync("{\"error\":\"Target is not in the active blocklist\"}");
                return;
            }
            ctx.Response.StatusCode = 200;
            ctx.Response.ContentType = "application/json";
            await ctx.Response.WriteAsync("{\"ok\":true}");
        });

        app.MapPost("/api/block/preview", async (HttpContext ctx) =>
        {
            if (showBlockPreview is null)
            {
                ctx.Response.StatusCode = 503;
                await ctx.Response.WriteAsync("{\"error\":\"Notification preview is unavailable\"}");
                return;
            }
            var target = "example.exe";
            if (ctx.Request.ContentLength is > 0)
            {
                using var doc = await System.Text.Json.JsonDocument.ParseAsync(ctx.Request.Body, cancellationToken: ctx.RequestAborted);
                if (doc.RootElement.TryGetProperty("target", out var targetProp) && targetProp.ValueKind == System.Text.Json.JsonValueKind.String)
                    target = BlockEntryHelper.NormalizeIdentifier(targetProp.GetString()) ?? target;
            }
            showBlockPreview(target);
            ctx.Response.ContentType = "application/json";
            await ctx.Response.WriteAsync("{\"ok\":true}");
        });

        var blockMediaDirectory = Path.GetDirectoryName(dbPath)!;
        string? CurrentBlockMediaPath()
        {
            var configured = BlockMediaPath(blockMediaDirectory, LiveStatusStore.Settings.BlockMediaType);
            if (File.Exists(configured)) return configured;
            var legacy = Path.Combine(blockMediaDirectory, "block-notification.png");
            return File.Exists(legacy) ? legacy : null;
        }

        async Task SendBlockMedia(HttpContext ctx)
        {
            var path = CurrentBlockMediaPath();
            if (path is null)
            {
                ctx.Response.StatusCode = 404;
                return;
            }
            ctx.Response.ContentType = LiveStatusStore.Settings.BlockMediaType switch
            {
                "image/jpeg" => "image/jpeg",
                "image/gif" => "image/gif",
                "video/mp4" => "video/mp4",
                "video/webm" => "video/webm",
                _ => "image/png"
            };
            ctx.Response.Headers.CacheControl = "no-store";
            ctx.Response.Headers["X-Content-Type-Options"] = "nosniff";
            await ctx.Response.SendFileAsync(path, ctx.RequestAborted);
        }
        app.MapGet("/api/block/media", SendBlockMedia);
        app.MapGet("/api/block/image", SendBlockMedia); // v4.2.1 extension compatibility

        async Task UploadBlockMedia(HttpContext ctx)
        {
            if (ctx.Request.ContentLength is > (MaxBlockVideoBytes * 2L + MaxBlockImageBytes * 2L))
            {
                ctx.Response.StatusCode = 413;
                await ctx.Response.WriteAsync("{\"error\":\"Media file is too large\"}");
                return;
            }

            try
            {
                using var doc = await System.Text.Json.JsonDocument.ParseAsync(ctx.Request.Body, cancellationToken: ctx.RequestAborted);
                var dataUrl = doc.RootElement.TryGetProperty("dataUrl", out var dataProp) ? dataProp.GetString() : null;
                var mediaType = MediaTypeFromDataUrl(dataUrl);
                if (mediaType is null)
                    throw new ArgumentException("Choose a PNG, JPEG, GIF, MP4, or WebM file");

                var bytes = DecodeDataUrl(dataUrl!);
                var isVideo = mediaType.StartsWith("video/", StringComparison.Ordinal);
                var limit = isVideo ? MaxBlockVideoBytes : MaxBlockImageBytes;
                if (bytes.Length == 0 || bytes.Length > limit)
                    throw new ArgumentException(isVideo ? "Video must be 8 MB or smaller" : "Image or GIF must be 4 MB or smaller");

                byte[]? posterBytes = null;
                if (isVideo)
                {
                    var posterDataUrl = doc.RootElement.TryGetProperty("posterDataUrl", out var posterProp) ? posterProp.GetString() : null;
                    if (MediaTypeFromDataUrl(posterDataUrl) is not ("image/png" or "image/jpeg"))
                        throw new ArgumentException("Could not create a preview frame for this video");
                    posterBytes = DecodeDataUrl(posterDataUrl!);
                }

                SaveBlockMedia(bytes, mediaType, blockMediaDirectory, posterBytes);
                var version = DateTime.UtcNow.Ticks.ToString("x", CultureInfo.InvariantCulture);
                saveSetting?.Invoke("block_media_type", mediaType);
                saveSetting?.Invoke("block_image_version", version);
                ctx.Response.ContentType = "application/json";
                await ctx.Response.WriteAsync($"{{\"ok\":true,\"version\":\"{version}\",\"mediaType\":\"{mediaType}\"}}");
            }
            catch (Exception ex) when (ex is ArgumentException or FormatException or OutOfMemoryException)
            {
                ctx.Response.StatusCode = 400;
                ctx.Response.ContentType = "application/json";
                await using var json = new System.Text.Json.Utf8JsonWriter(ctx.Response.BodyWriter);
                json.WriteStartObject();
                json.WriteString("error", ex is FormatException or OutOfMemoryException
                    ? "The selected media file is invalid"
                    : ex.Message);
                json.WriteEndObject();
                await json.FlushAsync(ctx.RequestAborted);
            }
        }
        app.MapPost("/api/block/media", UploadBlockMedia);
        app.MapPost("/api/block/image", UploadBlockMedia); // v4.2.1 dashboard compatibility

        async Task DeleteBlockMedia(HttpContext ctx)
        {
            DeleteBlockMediaFiles(blockMediaDirectory);
            saveSetting?.Invoke("block_media_type", "");
            saveSetting?.Invoke("block_image_version", "");
            ctx.Response.ContentType = "application/json";
            await ctx.Response.WriteAsync("{\"ok\":true}");
        }
        app.MapDelete("/api/block/media", DeleteBlockMedia);
        app.MapDelete("/api/block/image", DeleteBlockMedia);

        app.MapGet("/api/block/stats", async (HttpContext ctx) =>
        {
            var dateText = ctx.Request.Query["date"].FirstOrDefault();
            if (!TryParseLocalDay(dateText, out var localDay))
            { ctx.Response.StatusCode = 400; return; }
            var dayStart = DateTime.SpecifyKind(localDay, DateTimeKind.Local).ToUniversalTime();
            var dayEnd = DateTime.SpecifyKind(localDay.AddDays(1), DateTimeKind.Local).ToUniversalTime();
            using var conn = new Microsoft.Data.Sqlite.SqliteConnection($"Data Source={dbPath}");
            await conn.OpenAsync();
            using var cmd = conn.CreateCommand();
            cmd.CommandText = """
                SELECT blocked_exe, blocked_action, COUNT(*) as cnt, MAX(timestamp) AS last_attempt
                FROM block_log
                WHERE timestamp >= $dayStart AND timestamp < $dayEnd
                GROUP BY blocked_exe, blocked_action
                ORDER BY last_attempt DESC, cnt DESC
                """;
            cmd.Parameters.AddWithValue("$dayStart", dayStart.ToString("o", CultureInfo.InvariantCulture));
            cmd.Parameters.AddWithValue("$dayEnd", dayEnd.ToString("o", CultureInfo.InvariantCulture));
            using var arr = new System.Text.Json.Utf8JsonWriter(ctx.Response.BodyWriter);
            arr.WriteStartArray();
            using var r = await cmd.ExecuteReaderAsync();
            while (await r.ReadAsync())
            {
                arr.WriteStartObject();
                arr.WriteString("target", r.GetString(0));
                arr.WriteString("exe", r.GetString(0));
                arr.WriteString("action", r.GetString(1));
                arr.WriteNumber("count", r.GetInt32(2));
                arr.WriteString("lastAttempt", r.IsDBNull(3) ? "" : r.GetString(3));
                arr.WriteEndObject();
            }
            arr.WriteEndArray();
            await arr.FlushAsync();
            ctx.Response.StatusCode = 200;
            ctx.Response.ContentType = "application/json";
        });

        await app.RunAsync(ct);
    }

    private static void SetStaticAssetCacheHeaders(HttpContext context)
    {
        if (context.Request.Path.StartsWithSegments("/assets"))
            context.Response.Headers.CacheControl = "public, max-age=31536000, immutable";
    }

    private static long TotalStorageBytes(string dbPath)
    {
        long total = 0;
        foreach (var path in new[] { dbPath, dbPath + "-wal", dbPath + "-shm" })
            if (File.Exists(path)) total += new FileInfo(path).Length;
        var directory = Path.GetDirectoryName(dbPath);
        if (directory is null || !Directory.Exists(directory)) return total;
        foreach (var pattern in new[] { "block-notification-*", "*.log" })
            foreach (var path in Directory.EnumerateFiles(directory, pattern, SearchOption.TopDirectoryOnly))
                total += new FileInfo(path).Length;
        return total;
    }

    private static void WriteBoundedLog(string path, string message)
    {
        try
        {
            if (File.Exists(path) && new FileInfo(path).Length > 1024 * 1024)
                File.Move(path, path + ".previous", true);
            File.AppendAllText(path, message);
        }
        catch { }
    }

    private static bool TryParseLocalDay(string? value, out DateTime localDay)
    {
        if (string.IsNullOrWhiteSpace(value))
        {
            localDay = DateTime.Now.Date;
            return true;
        }
        if (!DateTime.TryParseExact(value, "yyyy-MM-dd", CultureInfo.InvariantCulture,
                DateTimeStyles.None, out var parsed) || parsed.Date > DateTime.Now.Date)
        {
            localDay = default;
            return false;
        }
        localDay = DateTime.SpecifyKind(parsed.Date, DateTimeKind.Local);
        return true;
    }

    private static string CsvCell(string value)
    {
        if (value.Length > 0 && value[0] is '=' or '+' or '-' or '@' or '\t' or '\r') value = "'" + value;
        return $"\"{value.Replace("\"", "\"\"")}\"";
    }
}

[JsonSourceGenerationOptions(PropertyNamingPolicy = JsonKnownNamingPolicy.CamelCase)]
[JsonSerializable(typeof(BrowserEventDto))]
[JsonSerializable(typeof(BrowserInputDto))]
[JsonSerializable(typeof(MediaStateDto))]
[JsonSerializable(typeof(DashboardResponse))]
[JsonSerializable(typeof(SummaryDto))]
[JsonSerializable(typeof(TimelineBlockDto))]
[JsonSerializable(typeof(TopAppDto))]
[JsonSerializable(typeof(HeatmapEntryDto))]
[JsonSerializable(typeof(CategoryEntryDto))]
[JsonSerializable(typeof(LiveStatusDto))]
[JsonSerializable(typeof(InputSummaryDto))]
[JsonSerializable(typeof(BrowserEntryDto))]
[JsonSerializable(typeof(BrowserEntryDto[]))]
[JsonSerializable(typeof(AudioSessionDto))]
[JsonSerializable(typeof(AudioSessionDto[]))]
[JsonSerializable(typeof(WebMediaSummaryDto))]
[JsonSerializable(typeof(AppSettings))]
[JsonSerializable(typeof(IdleReview[]))]
[JsonSerializable(typeof(OfflineEntry[]))]
[JsonSerializable(typeof(OfflineRequest))]
[JsonSerializable(typeof(string[]))]
[JsonSerializable(typeof(BlockEntry[]))]
[JsonSerializable(typeof(BrowserBlockResponseDto))]
[JsonSerializable(typeof(UpdateStatusDto))]
internal partial class AppJsonContext : JsonSerializerContext { }

public sealed record BrowserBlockPresentationDto(
    string Target, string Title, string Message, string? ImageUrl, string? MediaUrl, string MediaType,
    int RepeatIntervalSeconds, string Position, string MediaLayout, bool Continuous, string Surface);

public sealed record BrowserBlockResponseDto(
    bool Ok, bool Blocked, string Action, BrowserBlockPresentationDto? Presentation);

public sealed record BlockEntry(string I, string M, string? E, string? A = null)
{
    public bool IsExpired() => M == "t" && E is not null &&
        DateTime.TryParse(E, null, DateTimeStyles.RoundtripKind, out var expires) &&
        DateTime.UtcNow >= expires;
}

public static class BlockEntryHelper
{
    private static readonly HashSet<string> ProtectedTargets = new(StringComparer.OrdinalIgnoreCase)
    {
        "timelens.exe", "dwm.exe", "csrss.exe", "winlogon.exe",
        "services.exe", "lsass.exe", "svchost.exe", "system", "idle",
        "localhost", "127.0.0.1", "::1"
    };

    public static BlockEntry[]? TryParseBlockEntries(string json)
    {
        if (string.IsNullOrWhiteSpace(json) || json == "[]") return null;
        BlockEntry[]? parsed = null;
        try
        {
            parsed = System.Text.Json.JsonSerializer.Deserialize(json, AppJsonContext.Default.BlockEntryArray);
        }
        catch { }

        if (parsed is null)
        {
            try
            {
                var legacy = System.Text.Json.JsonSerializer.Deserialize(json, AppJsonContext.Default.StringArray);
                parsed = legacy?.Select(s => new BlockEntry(s, "u", null, null)).ToArray();
            }
            catch { }
        }

        if (parsed is null) return null;

        var normalized = new List<BlockEntry>(Math.Min(parsed.Length, 200));
        var seen = new HashSet<string>(StringComparer.OrdinalIgnoreCase);
        foreach (var entry in parsed)
        {
            var id = NormalizeIdentifier(entry.I);
            if (id is null || !seen.Add(id)) continue;
            var mode = entry.M == "t" ? "t" : "u";
            if (mode == "t" && (entry.E is null ||
                !DateTime.TryParse(entry.E, null, DateTimeStyles.RoundtripKind, out _)))
                continue;
            normalized.Add(new BlockEntry(id, mode, mode == "t" ? entry.E : null, NormalizeAction(id, entry.A)));
            if (normalized.Count == 200) break;
        }
        return normalized.Count == 0 ? null : normalized.ToArray();
    }

    public static string Serialize(IEnumerable<BlockEntry> entries) =>
        System.Text.Json.JsonSerializer.Serialize(entries.ToArray(), AppJsonContext.Default.BlockEntryArray);

    public static string? NormalizeIdentifier(string? raw)
    {
        if (string.IsNullOrWhiteSpace(raw)) return null;
        var value = raw.Trim().Trim('"', '\'').ToLowerInvariant();
        if (value.Length > 512) return null;

        if (value.Contains('\\'))
            value = Path.GetFileName(value);

        if (value.EndsWith(".exe", StringComparison.OrdinalIgnoreCase))
        {
            if (value.IndexOfAny(Path.GetInvalidFileNameChars()) >= 0 || value.Contains('/')) return null;
            return value;
        }

        if (!value.Contains("://", StringComparison.Ordinal))
            value = "https://" + value.TrimStart('*', '.');
        if (!Uri.TryCreate(value, UriKind.Absolute, out var uri) || string.IsNullOrWhiteSpace(uri.Host))
            return null;

        var host = uri.IdnHost.Trim('.').ToLowerInvariant();
        if (host.StartsWith("www.", StringComparison.Ordinal)) host = host[4..];
        return Uri.CheckHostName(host) == UriHostNameType.Unknown ? null : host;
    }

    public static bool IsExecutable(BlockEntry entry) =>
        entry.I.EndsWith(".exe", StringComparison.OrdinalIgnoreCase);

    public static string? NormalizeAction(string identifier, string? action)
        => BlockTargetAction.Normalize(identifier, action);

    public static string ActionFor(BlockEntry entry, string? fallback)
    {
        return BlockTargetAction.Resolve(entry.I, entry.A, fallback);
    }

    public static bool IsProtected(string identifier) => ProtectedTargets.Contains(identifier);

    public static bool IsUnsafeShellAction(BlockEntry entry, string? fallback)
        => BlockTargetAction.IsUnsafeShellAction(entry.I, entry.A, fallback);

    public static bool MatchesExecutable(BlockEntry entry, string executable) =>
        IsExecutable(entry) && string.Equals(
            Path.GetFileName(entry.I), Path.GetFileName(executable), StringComparison.OrdinalIgnoreCase);

    public static bool MatchesDomain(BlockEntry entry, string host)
    {
        if (IsExecutable(entry)) return false;
        var normalizedHost = NormalizeIdentifier(host);
        return normalizedHost is not null &&
            (string.Equals(normalizedHost, entry.I, StringComparison.OrdinalIgnoreCase) ||
             normalizedHost.EndsWith("." + entry.I, StringComparison.OrdinalIgnoreCase));
    }
}
