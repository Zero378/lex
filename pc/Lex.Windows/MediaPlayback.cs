using Lex.Core;
using Windows.Media.Control;

namespace Lex.Windows;

internal sealed partial class WindowsDesktop : IMediaDesktop
{
    private GlobalSystemMediaTransportControlsSessionManager? players;

    private async Task<(GlobalSystemMediaTransportControlsSession Player, Playback Track)?> CurrentTrack(CancellationToken ct)
    {
        players ??= await GlobalSystemMediaTransportControlsSessionManager.RequestAsync().AsTask(ct);
        var player = players?.GetCurrentSession();
        if (player == null) return null;
        var media = await player.TryGetMediaPropertiesAsync().AsTask(ct);
        var state = player.GetPlaybackInfo();
        var line = player.GetTimelineProperties();
        if (media == null || state == null || line == null) return null;

        bool playing = state.PlaybackStatus == GlobalSystemMediaTransportControlsSessionPlaybackStatus.Playing;
        long duration = line.EndTime > line.StartTime && line.StartTime >= TimeSpan.Zero
            ? (long)(line.EndTime - line.StartTime).TotalMilliseconds : 0;
        double position = line.Position.TotalMilliseconds - line.StartTime.TotalMilliseconds;
        if (playing && line.LastUpdatedTime > DateTimeOffset.UnixEpoch)
        {
            var age = Math.Max(0, (DateTimeOffset.UtcNow - line.LastUpdatedTime).TotalMilliseconds);
            position += age * (state.PlaybackRate ?? 1);
        }
        string id = Wire.Hash($"{player.SourceAppUserModelId}\n{media.Title}\n{media.Artist}\n{media.TrackNumber}\n{duration}");
        static string Label(string? value) => value is { Length: > 240 } ? value[..240] : value ?? "";
        return (player, new Playback(id, Label(media.Title), Label(media.Artist),
            Math.Clamp((long)position, 0, duration), duration, playing, duration > 0 && state.Controls.IsPlaybackPositionEnabled));
    }

    public async Task<Playback?> NowPlaying(CancellationToken ct) => (await CurrentTrack(ct))?.Track;

    public async Task<bool> Seek(string trackId, long positionMs, CancellationToken ct)
    {
        // The Windows user can change track or player while the phone slider is down.
        var current = await CurrentTrack(ct);
        if (current is not { } item || item.Track.Id != trackId || !item.Track.CanSeek ||
            positionMs < 0 || positionMs > item.Track.DurationMs) return false;
        var line = item.Player.GetTimelineProperties();
        var target = line.StartTime + TimeSpan.FromMilliseconds(positionMs);
        if (target > line.EndTime || (line.MaxSeekTime > line.MinSeekTime &&
            (target < line.MinSeekTime || target > line.MaxSeekTime))) return false;
        ct.ThrowIfCancellationRequested();
        return await item.Player.TryChangePlaybackPositionAsync(target.Ticks).AsTask(ct);
    }
}
