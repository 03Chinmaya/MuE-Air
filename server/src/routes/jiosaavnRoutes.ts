import { safeError } from '../lib/errors.js';
/**
 * JioSaavn Proxy Routes (Hono)
 * Proxies JioSaavn API queries with proper User-Agent and Referer headers
 * to prevent Akamai 403 Access Denied blocks on Web and mobile.
 */

import { Hono } from 'hono';

export const jiosaavnRoutes = new Hono();

const jioSaavnCache = new Map<string, { body: string; status: number; expiresAt: number }>();

interface JioSaavnTrackDto {
  id: string;
  title: string;
  artists: string[];
  artworkUrl: string | null;
  durationMs: number;
  provider: 'jiosaavn';
}

const LRU_MAX = 100;
const LRU_TTL_MS = 60_000;
const autocompleteCache = new Map<string, { suggestions: string[]; expiresAt: number }>();
const searchCache = new Map<string, { tracks: JioSaavnTrackDto[]; expiresAt: number }>();

function lruGet<T>(cache: Map<string, { expiresAt: number } & T>, key: string): T | null {
  const entry = cache.get(key);
  if (!entry) return null;
  if (Date.now() > entry.expiresAt) {
    cache.delete(key);
    return null;
  }
  cache.delete(key);
  cache.set(key, entry);
  return entry;
}

function lruSet<T>(cache: Map<string, { expiresAt: number } & T>, key: string, value: T): void {
  if (cache.has(key)) cache.delete(key);
  while (cache.size >= LRU_MAX) {
    const oldest = cache.keys().next().value;
    if (oldest === undefined) break;
    cache.delete(oldest);
  }
  cache.set(key, { ...value, expiresAt: Date.now() + LRU_TTL_MS });
}

function unescapeHtml(text: string): string {
  return (text || '')
    .replace(/&amp;/g, '&')
    .replace(/&quot;/g, '"')
    .replace(/&#039;/g, "'")
    .replace(/&apos;/g, "'")
    .replace(/&lt;/g, '<')
    .replace(/&gt;/g, '>')
    .trim();
}

function upgradeArtworkUrl(url?: string | null): string | null {
  if (!url) return null;
  return url
    .replace(/50x50/g, '500x500')
    .replace(/150x150/g, '500x500')
    .replace(/250x250/g, '500x500');
}

const JIOSAAVN_HEADERS = {
  'User-Agent': 'Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0.0.0 Safari/537.36',
  Referer: 'https://www.jiosaavn.com/',
};

async function fetchJsonWithTimeout(url: string, timeoutMs: number): Promise<any | null> {
  const controller = new AbortController();
  let timeoutId: ReturnType<typeof setTimeout> | undefined;
  try {
    const fetchPromise = fetch(url, {
      headers: JIOSAAVN_HEADERS,
      signal: controller.signal,
    }).then(async (res) => (res.ok ? res.json() : null));

    const timeoutPromise = new Promise<null>((resolve) => {
      timeoutId = setTimeout(() => {
        controller.abort();
        resolve(null);
      }, timeoutMs);
    });

    return await Promise.race([fetchPromise, timeoutPromise]);
  } catch {
    return null;
  } finally {
    if (timeoutId !== undefined) clearTimeout(timeoutId);
  }
}

jiosaavnRoutes.get('/autocomplete', async (c) => {
  const rawQuery = (c.req.query('q') || '').trim();
  if (rawQuery.length < 2) {
    return c.json({ suggestions: [] });
  }

  const cacheKey = rawQuery.toLowerCase();
  const cached = lruGet(autocompleteCache, cacheKey);
  if (cached) {
    return c.json({ suggestions: cached.suggestions });
  }

  const upstreamUrl = `https://www.jiosaavn.com/api.php?__call=autocomplete.get&query=${encodeURIComponent(rawQuery)}&api_version=4&_format=json&_marker=0&ctx=web6dot0`;
  const data = await fetchJsonWithTimeout(upstreamUrl, 500);
  if (!data) {
    return c.json({ suggestions: [] });
  }

  const seen = new Set<string>();
  const suggestions: string[] = [];

  const pushSuggestion = (raw?: string | null) => {
    const cleaned = unescapeHtml(String(raw || ''));
    if (!cleaned) return;
    const key = cleaned.toLowerCase();
    if (seen.has(key)) return;
    seen.add(key);
    suggestions.push(cleaned);
  };

  const sections = ['topquery', 'songs', 'albums', 'artists', 'playlists'];
  for (const section of sections) {
    const items = Array.isArray(data?.[section]?.data) ? data[section].data : [];
    for (const item of items) {
      pushSuggestion(item?.title || item?.name);
      if (suggestions.length >= 5) break;
    }
    if (suggestions.length >= 5) break;
  }

  const top5 = suggestions.slice(0, 5);
  lruSet(autocompleteCache, cacheKey, { suggestions: top5 });
  return c.json({ suggestions: top5 });
});

jiosaavnRoutes.get('/search', async (c) => {
  const rawQuery = (c.req.query('q') || '').trim();
  const parsedLimit = Number.parseInt(c.req.query('limit') || '20', 10);
  const limit = Number.isFinite(parsedLimit) && parsedLimit > 0 ? Math.min(parsedLimit, 50) : 20;

  if (rawQuery.length < 2) {
    return c.json({ tracks: [] });
  }

  const cacheKey = `${rawQuery.toLowerCase()}::${limit}`;
  const cached = lruGet(searchCache, cacheKey);
  if (cached) {
    return c.json({ tracks: cached.tracks });
  }

  const upstreamUrl = `https://www.jiosaavn.com/api.php?__call=search.getResults&_format=json&_marker=0&api_version=4&ctx=web6dot0&n=${limit}&p=1&q=${encodeURIComponent(rawQuery)}`;
  const data = await fetchJsonWithTimeout(upstreamUrl, 750);
  if (!data) {
    return c.json({ tracks: [] });
  }

  const results = Array.isArray(data?.results) ? data.results : [];
  const tracks: JioSaavnTrackDto[] = [];

  for (const item of results) {
    const id = String(item?.id || '').trim();
    const title = unescapeHtml(item?.title || item?.name || '');
    if (!id || !title) continue;

    const primaryArtistsRaw = item?.more_info?.artistMap?.primary_artists;
    let artists: string[] = [];
    if (Array.isArray(primaryArtistsRaw) && primaryArtistsRaw.length > 0) {
      artists = primaryArtistsRaw
        .map((a: any) => unescapeHtml(String(a?.name || '')))
        .filter(Boolean);
    } else {
      const subtitle = unescapeHtml(String(item?.subtitle || ''));
      if (subtitle) {
        artists = subtitle
          .split(',')
          .map((part) => part.trim())
          .filter(Boolean);
      }
    }

    const durationSec = Number.parseInt(String(item?.more_info?.duration || item?.duration || '0'), 10);
    const durationMs = Number.isFinite(durationSec) && durationSec > 0 ? durationSec * 1000 : 0;

    tracks.push({
      id,
      title,
      artists,
      artworkUrl: upgradeArtworkUrl(item?.image),
      durationMs,
      provider: 'jiosaavn',
    });

    if (tracks.length >= limit) break;
  }

  lruSet(searchCache, cacheKey, { tracks });
  return c.json({ tracks });
});

jiosaavnRoutes.get('/*', async (c) => {
  const url = new URL(c.req.url);
  const cacheKey = url.search;
  const cached = jioSaavnCache.get(cacheKey);
  if (cached && cached.expiresAt > Date.now()) {
    return c.newResponse(cached.body, cached.status as any, {
      'Content-Type': 'application/json',
      'X-Cache': 'HIT',
    });
  }

  const targetUrl = `https://www.jiosaavn.com/api.php${url.search}`;

  const ctrl = new AbortController();
  const timeout = setTimeout(() => ctrl.abort(), 6000);

  try {
    const res = await fetch(targetUrl, {
      signal: ctrl.signal,
      headers: {
        'User-Agent':
          'Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Safari/537.36',
        Accept: 'application/json, text/plain, */*',
        Referer: 'https://www.jiosaavn.com/',
      },
    });
    clearTimeout(timeout);

    const text = await res.text();
    const cleanJson = text.trim().replace(/^[^{[]*/, '').replace(/[^}\]]*$/, '');

    if (res.ok && cleanJson.length > 2) {
      jioSaavnCache.set(cacheKey, {
        body: cleanJson,
        status: res.status,
        expiresAt: Date.now() + 5 * 60 * 1000,
      });
    }

    return c.newResponse(cleanJson, res.status as any, {
      'Content-Type': 'application/json',
    });
  } catch (err: any) {
    clearTimeout(timeout);
    return c.json(safeError(err, c, 500), 502);
  }
});
