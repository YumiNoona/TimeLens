using System.Diagnostics;
using System.Reflection;
using System.Security.Cryptography;
using System.Text;
using System.Text.Json;
using TimeLens.Api.Dtos;

namespace TimeLens.Api.Services;

public sealed class UpdateService : IDisposable
{
    public const string DefaultFeedUrl = "https://timelens.venusapp.in/api/latest-release";
    private const long MaximumDownloadBytes = 250L * 1024 * 1024;
    private readonly HttpClient _httpClient;
    private readonly string _feedUrl;
    private readonly SemaphoreSlim _installGate = new(1, 1);
    private bool _disposed;

    private sealed record ReleaseManifest(string Version, Uri DownloadUri, string Sha256, long Size, string? ReleaseNotes);

    public UpdateService(string? feedUrl = null)
    {
        _feedUrl = feedUrl
            ?? Environment.GetEnvironmentVariable("TIMELENS_UPDATE_FEED_URL")
            ?? DefaultFeedUrl;
        _httpClient = new HttpClient
        {
            Timeout = TimeSpan.FromSeconds(30)
        };
        _httpClient.DefaultRequestHeaders.UserAgent.ParseAdd("TimeLens-Updater/1.0");
    }

    public async Task<UpdateStatusDto> CheckAsync(CancellationToken cancellationToken = default)
    {
        var current = CurrentVersion();
        try
        {
            var manifest = await GetManifestAsync(cancellationToken);
            var available = ParseVersion(manifest.Version) > ParseVersion(current);
            return new UpdateStatusDto
            {
                CurrentVersion = current,
                LatestVersion = manifest.Version,
                UpdateAvailable = available,
                ReleaseNotes = manifest.ReleaseNotes,
                Message = available
                    ? $"TimeLens {manifest.Version} is available to install."
                    : "You have the latest production version."
            };
        }
        catch
        {
            return new UpdateStatusDto
            {
                CurrentVersion = current,
                Message = "TimeLens could not check for updates.",
                Error = "The update service is unavailable. Try again later."
            };
        }
    }

    public async Task<UpdateStatusDto> DownloadAndStageAsync(CancellationToken cancellationToken = default)
    {
        var current = CurrentVersion();
        string? temporaryPath = null;
        await _installGate.WaitAsync(cancellationToken);
        try
        {
            var manifest = await GetManifestAsync(cancellationToken);
            if (ParseVersion(manifest.Version) <= ParseVersion(current))
            {
                return new UpdateStatusDto
                {
                    CurrentVersion = current,
                    LatestVersion = manifest.Version,
                    ReleaseNotes = manifest.ReleaseNotes,
                    Message = "You have the latest production version."
                };
            }

            var executablePath = Environment.ProcessPath
                ?? throw new InvalidOperationException("The current executable path is unavailable.");
            var executableName = Path.GetFileName(executablePath);
            if (!executableName.Equals("TimeLens.exe", StringComparison.OrdinalIgnoreCase) &&
                !executableName.Equals("TimeLens.TrayApp.exe", StringComparison.OrdinalIgnoreCase))
                throw new InvalidOperationException("Updates are available only in the packaged TimeLens app.");
            EnsureInstallDirectoryIsWritable(executablePath);

            var updateDirectory = Path.Combine(
                Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData),
                "TimeLens", "updates");
            Directory.CreateDirectory(updateDirectory);
            var stagedPath = Path.Combine(updateDirectory, $"TimeLens-{manifest.Version}.exe");
            temporaryPath = stagedPath + $".{Guid.NewGuid():N}.new";

            using var downloadDeadline = CancellationTokenSource.CreateLinkedTokenSource(cancellationToken);
            downloadDeadline.CancelAfter(TimeSpan.FromMinutes(5));
            var downloadToken = downloadDeadline.Token;
            using (var response = await _httpClient.GetAsync(
                manifest.DownloadUri, HttpCompletionOption.ResponseHeadersRead, downloadToken))
            {
                response.EnsureSuccessStatusCode();
                if (response.RequestMessage?.RequestUri?.Scheme != Uri.UriSchemeHttps)
                    throw new InvalidDataException("The update download did not use HTTPS.");
                if (response.Content.Headers.ContentLength is > MaximumDownloadBytes)
                    throw new InvalidDataException("The update is larger than the supported limit.");

                await using var source = await response.Content.ReadAsStreamAsync(downloadToken);
                await using var destination = new FileStream(
                    temporaryPath, FileMode.Create, FileAccess.Write, FileShare.None,
                    81920, FileOptions.Asynchronous | FileOptions.SequentialScan);
                await UpdateDownload.CopyAsync(source, destination,
                    manifest.Size > 0 ? manifest.Size : MaximumDownloadBytes, downloadToken);
            }

            var fileInfo = new FileInfo(temporaryPath);
            if (fileInfo.Length == 0 || fileInfo.Length > MaximumDownloadBytes ||
                (manifest.Size > 0 && fileInfo.Length != manifest.Size))
                throw new InvalidDataException("The update download is incomplete.");

            await using (var executable = File.OpenRead(temporaryPath))
            {
                if (!HasValidPeHeader(executable))
                    throw new InvalidDataException("The update is not a Windows executable.");
                executable.Position = 0;
                var actualHash = Convert.ToHexString(await SHA256.HashDataAsync(executable, cancellationToken));
                if (!actualHash.Equals(manifest.Sha256, StringComparison.OrdinalIgnoreCase))
                    throw new InvalidDataException("The update checksum does not match the release.");
            }
            AuthenticodeVerifier.EnsureTrustedUpdate(executablePath, temporaryPath);

            File.Move(temporaryPath, stagedPath, overwrite: true);
            StartReplacementProcess(stagedPath, executablePath, current, manifest.Version);
            return new UpdateStatusDto
            {
                CurrentVersion = current,
                LatestVersion = manifest.Version,
                UpdateAvailable = true,
                Restarting = true,
                ReleaseNotes = manifest.ReleaseNotes,
                Message = $"TimeLens {manifest.Version} is verified. Restarting to finish the update…"
            };
        }
        catch (Exception)
        {
            if (temporaryPath is not null)
            {
                try { File.Delete(temporaryPath); } catch { }
            }
            return new UpdateStatusDto
            {
                CurrentVersion = current,
                Message = "The update was not installed.",
                Error = "TimeLens could not verify or replace the executable. Try downloading it from the website."
            };
        }
        finally
        {
            _installGate.Release();
        }
    }

    private async Task<ReleaseManifest> GetManifestAsync(CancellationToken cancellationToken)
    {
        if (!Uri.TryCreate(_feedUrl, UriKind.Absolute, out var feedUri) || feedUri.Scheme != Uri.UriSchemeHttps)
            throw new InvalidOperationException("The update feed must use HTTPS.");

        using var deadline = CancellationTokenSource.CreateLinkedTokenSource(cancellationToken);
        deadline.CancelAfter(TimeSpan.FromSeconds(30));
        using var response = await _httpClient.GetAsync(feedUri, HttpCompletionOption.ResponseHeadersRead, deadline.Token);
        response.EnsureSuccessStatusCode();
        if (response.RequestMessage?.RequestUri?.Scheme != Uri.UriSchemeHttps)
            throw new InvalidDataException("The update feed did not use HTTPS.");
        await using var stream = await response.Content.ReadAsStreamAsync(deadline.Token);
        using var buffer = new MemoryStream();
        await UpdateDownload.CopyAsync(stream, buffer, 64 * 1024, deadline.Token);
        buffer.Position = 0;
        using var document = await JsonDocument.ParseAsync(buffer, cancellationToken: deadline.Token);
        var root = document.RootElement;
        var version = root.GetProperty("version").GetString() ?? "";
        var downloadUrl = root.GetProperty("downloadUrl").GetString() ?? "";
        var sha256 = root.GetProperty("sha256").GetString() ?? "";
        var size = root.TryGetProperty("size", out var sizeElement) ? sizeElement.GetInt64() : 0;
        var releaseNotes = root.TryGetProperty("releaseNotes", out var notesElement) && notesElement.ValueKind == JsonValueKind.String
            ? notesElement.GetString()
            : null;

        _ = ParseVersion(version);
        if (!Uri.TryCreate(downloadUrl, UriKind.Absolute, out var downloadUri) || downloadUri.Scheme != Uri.UriSchemeHttps)
            throw new InvalidDataException("The update download must use HTTPS.");
        if (sha256.Length != 64 || sha256.Any(character => !Uri.IsHexDigit(character)))
            throw new InvalidDataException("The update checksum is invalid.");
        if (size < 0 || size > MaximumDownloadBytes)
            throw new InvalidDataException("The update size is invalid.");

        return new ReleaseManifest(version, downloadUri, sha256, size, releaseNotes);
    }

    private static string CurrentVersion()
    {
        var version = Assembly.GetEntryAssembly()?.GetName().Version ?? new Version(0, 0, 0);
        return $"{version.Major}.{version.Minor}.{Math.Max(0, version.Build)}";
    }

    private static Version ParseVersion(string value)
    {
        if (!Version.TryParse(value, out var version) || version.Build < 0)
            throw new InvalidDataException("The release version is invalid.");
        return version;
    }

    private static void EnsureInstallDirectoryIsWritable(string executablePath)
    {
        var directory = Path.GetDirectoryName(executablePath)
            ?? throw new InvalidOperationException("The executable folder is unavailable.");
        var probe = Path.Combine(directory, $".timelens-write-{Guid.NewGuid():N}.tmp");
        try
        {
            using var stream = new FileStream(probe, FileMode.CreateNew, FileAccess.Write, FileShare.None);
        }
        finally
        {
            if (File.Exists(probe)) File.Delete(probe);
        }
    }

    private static bool HasValidPeHeader(Stream executable)
    {
        Span<byte> header = stackalloc byte[64];
        if (executable.Read(header) != header.Length || header[0] != 'M' || header[1] != 'Z') return false;
        var peOffset = BitConverter.ToInt32(header[0x3c..0x40]);
        if (peOffset < 64 || peOffset > executable.Length - 4) return false;
        executable.Position = peOffset;
        Span<byte> signature = stackalloc byte[4];
        return executable.Read(signature) == 4 && signature.SequenceEqual("PE\0\0"u8);
    }

    private static string PowerShellLiteral(string value) => $"'{value.Replace("'", "''")}'";

    private static void StartReplacementProcess(string stagedPath, string executablePath, string fromVersion, string toVersion)
    {
        var updateDirectory = Path.GetDirectoryName(stagedPath)!;
        var scriptPath = Path.Combine(updateDirectory, $"apply-{Guid.NewGuid():N}.ps1");
        var backupPath = executablePath + ".previous";
        var processId = Environment.ProcessId;
        var staged = PowerShellLiteral(stagedPath);
        var target = PowerShellLiteral(executablePath);
        var script = PowerShellLiteral(scriptPath);
        var backup = PowerShellLiteral(backupPath);
        var updateArguments = PowerShellLiteral($"--updated --updated-from {fromVersion} --updated-to {toVersion}");
        var content = $$"""
            $ErrorActionPreference = 'Stop'
            for ($i = 0; $i -lt 120; $i++) {
              if (-not (Get-Process -Id {{processId}} -ErrorAction SilentlyContinue)) { break }
              Start-Sleep -Milliseconds 250
            }
            if (Get-Process -Id {{processId}} -ErrorAction SilentlyContinue) { exit 2 }
            Copy-Item -LiteralPath {{target}} -Destination {{backup}} -Force
            $copied = $false
            for ($i = 0; $i -lt 40; $i++) {
              try {
                Copy-Item -LiteralPath {{staged}} -Destination {{target}} -Force
                $copied = $true
                break
              } catch {
                Start-Sleep -Milliseconds 250
              }
            }
            if (-not $copied) {
              "$(Get-Date -Format o) Replacement failed" | Set-Content -LiteralPath (Join-Path {{PowerShellLiteral(updateDirectory)}} 'last-update.log') -Encoding utf8
              exit 3
            }
            "$(Get-Date -Format o) Replacement complete" | Set-Content -LiteralPath (Join-Path {{PowerShellLiteral(updateDirectory)}} 'last-update.log') -Encoding utf8
            try {
              $updatedProcess = Start-Process -FilePath {{target}} -ArgumentList {{updateArguments}} -WorkingDirectory {{PowerShellLiteral(Path.GetDirectoryName(executablePath)!)}} -PassThru
              Start-Sleep -Seconds 5
              if ($updatedProcess.HasExited) { throw 'Updated process exited during startup' }
            } catch {
              Copy-Item -LiteralPath {{backup}} -Destination {{target}} -Force
              Start-Process -FilePath {{target}} -ArgumentList '--updated' -WorkingDirectory {{PowerShellLiteral(Path.GetDirectoryName(executablePath)!)}}
              "$(Get-Date -Format o) Update rolled back after failed startup" | Set-Content -LiteralPath (Join-Path {{PowerShellLiteral(updateDirectory)}} 'last-update.log') -Encoding utf8
              exit 4
            }
            Remove-Item -LiteralPath {{backup}} -Force -ErrorAction SilentlyContinue
            Remove-Item -LiteralPath {{staged}} -Force -ErrorAction SilentlyContinue
            Remove-Item -LiteralPath {{script}} -Force -ErrorAction SilentlyContinue
            """;
        File.WriteAllText(scriptPath, content, new UTF8Encoding(encoderShouldEmitUTF8Identifier: false));

        var startInfo = new ProcessStartInfo
        {
            FileName = "powershell.exe",
            UseShellExecute = false,
            CreateNoWindow = true,
            WorkingDirectory = updateDirectory
        };
        foreach (var argument in new[]
        {
            "-NoLogo", "-NoProfile", "-NonInteractive", "-WindowStyle", "Hidden",
            "-ExecutionPolicy", "Bypass", "-File", scriptPath
        })
            startInfo.ArgumentList.Add(argument);
        _ = Process.Start(startInfo) ?? throw new InvalidOperationException("The update helper could not start.");
    }

    public void Dispose()
    {
        if (_disposed) return;
        _disposed = true;
        _httpClient.Dispose();
        _installGate.Dispose();
    }
}
