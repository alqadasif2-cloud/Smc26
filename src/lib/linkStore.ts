export interface NamedLink {
  id: string;
  title: string;
  url: string;
}

const LINKS_STORAGE_KEY = 'ytmacro_named_links';
const LEGACY_LINKS_KEY = 'ytmacro_video_links';

function makeId(): string {
  return `${Date.now().toString(36)}-${Math.random().toString(36).slice(2, 7)}`;
}

export const LinkStore = {
  load(): NamedLink[] {
    try {
      const raw = localStorage.getItem(LINKS_STORAGE_KEY);
      if (raw) {
        const parsed = JSON.parse(raw);
        if (Array.isArray(parsed)) {
          return parsed
            .filter(
              (item): item is { id?: unknown; title?: unknown; url: string } =>
                typeof item === 'object' &&
                item !== null &&
                typeof (item as { url?: unknown }).url === 'string'
            )
            .map((item, idx) => ({
              id: typeof item.id === 'string' && item.id ? item.id : makeId(),
              title:
                typeof item.title === 'string' && item.title.trim()
                  ? item.title.trim()
                  : `رابط ${idx + 1}`,
              url: item.url.trim(),
            }))
            .filter((item) => item.url.length > 0);
        }
      }

      // Migrate legacy newline-separated links if present
      const legacy = localStorage.getItem(LEGACY_LINKS_KEY);
      if (legacy && legacy.trim()) {
        const migrated = legacy
          .split(/\r?\n/)
          .map((line) => line.trim())
          .filter((line) => line.length > 0)
          .map((url, idx) => ({
            id: makeId(),
            title: `رابط ${idx + 1}`,
            url,
          }));
        if (migrated.length > 0) {
          this.save(migrated);
        }
        return migrated;
      }
    } catch {
      // Ignore storage errors
    }
    return [];
  },

  save(links: NamedLink[]): void {
    try {
      localStorage.setItem(LINKS_STORAGE_KEY, JSON.stringify(links));
      localStorage.setItem(LEGACY_LINKS_KEY, links.map((l) => l.url).join('\n'));
    } catch {
      // Ignore storage errors
    }
  },

  create(title: string, url: string, fallbackIndex: number): NamedLink {
    const cleanUrl = url.trim();
    const cleanTitle = title.trim() || `رابط ${fallbackIndex}`;
    return {
      id: makeId(),
      title: cleanTitle,
      url: cleanUrl,
    };
  },
};
