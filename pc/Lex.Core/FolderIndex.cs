namespace Lex.Core;

// A session owns one snapshot and one query result. Download authorization never uses this cache.
internal sealed class FolderIndex
{
    private const int PageSize = 48;
    private Dictionary<string, SharedFile>? snapshot;
    private string? directory;
    private Offer[]? offers;
    private SharedFile[] matches = [];
    private (string Query, string Order)? previous;
    private readonly object gate = new();

    // A hint avoids enumerating all preceding files for each selected row. It grants no access.
    public string? NameFor(string id)
    {
        lock (gate) return snapshot?.GetValueOrDefault(id) is { Push: false } row ? row.Name : null;
    }

    public object Browse(Settings settings, IEnumerable<SharedFile> source, bool refresh,
        string query, string order, int start, CancellationToken ct)
    {
        if (query.Length > 255 || start < 0 || order is not ("Name" or "Large" or "Small"))
            throw new InvalidDataException("Invalid file search");
        lock (gate)
        {
            ct.ThrowIfCancellationRequested();
            if (snapshot == null || refresh || directory != settings.ShareDir || offers != settings.Offers)
            {
                var files = new Dictionary<string, SharedFile>();
                foreach (var file in source)
                {
                    ct.ThrowIfCancellationRequested();
                    files.Add(file.Id, file);
                }
                snapshot = files;
                directory = settings.ShareDir;
                offers = settings.Offers;
                previous = null;
            }
            query = query.Trim();
            if (previous != (query, order))
            {
                var filtered = snapshot.Values.Where(f => f.Name.Contains(query, StringComparison.OrdinalIgnoreCase));
                var names = StringComparer.OrdinalIgnoreCase;
                var sorted = order switch {
                    "Large" => filtered.OrderByDescending(f => f.Size).ThenBy(f => f.Name, names),
                    "Small" => filtered.OrderBy(f => f.Size).ThenBy(f => f.Name, names),
                    _ => filtered.OrderBy(f => f.Name, names)
                };
                matches = sorted.ThenBy(f => f.Id, StringComparer.Ordinal).ToArray();
                previous = (query, order);
            }
            ct.ThrowIfCancellationRequested();
            int total = matches.Length;
            if (start >= total) start = 0;
            var items = matches.AsSpan(start, Math.Min(PageSize, total - start)).ToArray();
            return new { op = "list", items, total, start, next = start + items.Length < total ? start + items.Length : -1 };
        }
    }
}
