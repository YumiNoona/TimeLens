namespace TimeLens.Api.Services;

internal static class UpdateDownload
{
    // Reject the first byte beyond the budget before writing it to disk.
    internal static async Task CopyAsync(Stream source, Stream destination, long maximumBytes,
        CancellationToken cancellationToken)
    {
        ArgumentOutOfRangeException.ThrowIfNegative(maximumBytes);
        var buffer = new byte[64 * 1024];
        long written = 0;
        while (true)
        {
            cancellationToken.ThrowIfCancellationRequested();
            var remaining = maximumBytes - written;
            var readSize = remaining >= buffer.Length ? buffer.Length : (int)remaining + 1;
            var count = await source.ReadAsync(buffer.AsMemory(0, readSize), cancellationToken);
            if (count == 0) return;
            if (count > maximumBytes - written)
                throw new InvalidDataException("The update response exceeds the allowed size.");
            await destination.WriteAsync(buffer.AsMemory(0, count), cancellationToken);
            written += count;
        }
    }
}
