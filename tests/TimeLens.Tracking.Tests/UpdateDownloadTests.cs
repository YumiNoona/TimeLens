using TimeLens.Api.Services;
using Xunit;

public sealed class UpdateDownloadTests
{
    [Fact]
    public async Task ExactLimitAndEmptyResponsesComplete()
    {
        using var output = new MemoryStream();
        await UpdateDownload.CopyAsync(new MemoryStream(new byte[128]), output, 128, default);
        Assert.Equal(128, output.Length);
        await UpdateDownload.CopyAsync(Stream.Null, output, 0, default);
        Assert.Equal(128, output.Length);
    }

    [Fact]
    public async Task OversizedResponseNeverWritesPastLimit()
    {
        using var output = new MemoryStream();
        await Assert.ThrowsAsync<InvalidDataException>(() =>
            UpdateDownload.CopyAsync(new MemoryStream(new byte[200_000]), output, 100_000, default));
        Assert.InRange(output.Length, 0, 100_000);
    }

    [Fact]
    public async Task DeadlineCancelsAStalledResponse()
    {
        using var deadline = new CancellationTokenSource(TimeSpan.FromMilliseconds(50));
        using var output = new MemoryStream();
        await Assert.ThrowsAnyAsync<OperationCanceledException>(() =>
            UpdateDownload.CopyAsync(new StalledStream(), output, 100, deadline.Token));
        Assert.Equal(0, output.Length);
    }

    private sealed class StalledStream : MemoryStream
    {
        public override async ValueTask<int> ReadAsync(Memory<byte> buffer, CancellationToken cancellationToken = default)
        {
            await Task.Delay(Timeout.Infinite, cancellationToken);
            return 0;
        }
    }
}
