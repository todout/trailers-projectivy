import os
import re
import json
import time
import urllib.request
import urllib.parse
import http.client
from datetime import date

HEADERS = {
    'User-Agent': 'Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0.0.0 Safari/537.36',
    'Accept-Language': 'es-AR,es;q=0.9,en;q=0.8'
}

GEMINI_MODELS = [
    "gemini-3-flash-preview",
    "gemini-3.1-flash-lite",
    "gemini-flash-lite-latest",
]

ENV_SEARCH_PATHS = [
    os.path.join(os.path.dirname(__file__), '../.env'),
    '/home/pi/trailers-projectivy/.env',
    '/home/pi/Descargas/androidtvbackground-main/.env',
    os.path.join(os.getcwd(), '.env'),
    '.env',
]

PREF_SEARCH_PATHS = [
    '/home/pi/Descargas/androidtvbackground-main/user_preferences.json',
    '/home/pi/Descargas/fondos_peliculas_ES/user_preferences.json',
    os.path.join(os.path.dirname(__file__), '../user_preferences.json'),
]


def load_env_var(name):
    val = os.environ.get(name)
    if val:
        return val
    for env_path in ENV_SEARCH_PATHS:
        if os.path.exists(env_path):
            try:
                with open(env_path, 'r', encoding='utf-8') as f:
                    for line in f:
                        line = line.strip()
                        if line.startswith(f"{name}="):
                            v = line.split("=", 1)[1].strip().strip("'\"")
                            if v:
                                os.environ[name] = v
                                return v
            except Exception:
                pass
    return None


def call_gemini_api(prompt, api_key=None, timeout=35):
    key = api_key or load_env_var("GEMINI_API_KEY")
    if not key:
        print("  [Gemini API Warning]: No se encontró GEMINI_API_KEY en entorno ni en .env")
        return None

    for model in GEMINI_MODELS:
        for attempt in range(1, 3):
            try:
                url = f"https://generativelanguage.googleapis.com/v1beta/models/{model}:generateContent?key={key}"
                payload = json.dumps({
                    "contents": [{"parts": [{"text": prompt}]}],
                    "generationConfig": {"temperature": 0.9}
                }).encode('utf-8')
                req = urllib.request.Request(
                    url,
                    data=payload,
                    headers={'Content-Type': 'application/json'},
                    method='POST'
                )
                with urllib.request.urlopen(req, timeout=timeout) as res:
                    res_json = json.loads(res.read().decode('utf-8'))
                text = res_json['candidates'][0]['content']['parts'][0]['text']
                if text:
                    return text
            except Exception as e:
                print(f"  [Gemini Warning '{model}' intento {attempt}/2]: {e}")
                if attempt < 2:
                    time.sleep(2)
    return None


def load_user_preferences():
    for path in PREF_SEARCH_PATHS:
        if os.path.exists(path):
            try:
                with open(path, 'r', encoding='utf-8') as f:
                    prefs = json.load(f)
                likes, dislikes, all_rated = [], [], []
                for item in prefs.get('likes', []):
                    if isinstance(item, dict) and 'title' in item:
                        t = item['title']
                        all_rated.append(t)
                        genres = ", ".join(item.get('genres', []))
                        yr = item.get('year', '')
                        likes.append(f"{t} ({yr}, {genres})")
                for item in prefs.get('dislikes', []):
                    if isinstance(item, dict) and 'title' in item:
                        t = item['title']
                        all_rated.append(t)
                        genres = ", ".join(item.get('genres', []))
                        yr = item.get('year', '')
                        dislikes.append(f"{t} ({yr}, {genres})")
                for item in prefs.get('neutral', []):
                    if isinstance(item, dict) and 'title' in item:
                        all_rated.append(item['title'])
                return likes, dislikes, all_rated
            except Exception as e:
                print(f"  [Prefs Warning {path}]: {e}")
    return [], [], []


def tmdb_api_get(path):
    token = load_env_var("TMDB_TOKEN")
    if not token:
        return None
    url = f"https://api.themoviedb.org/3/{path}"
    req = urllib.request.Request(url, headers={
        "accept": "application/json",
        "Authorization": f"Bearer {token}"
    })
    with urllib.request.urlopen(req, timeout=10) as resp:
        return json.loads(resp.read().decode('utf-8'))


def _pick_best_tmdb_video(videos_list):
    """Elige el mejor tráiler oficial de YouTube devuelto por TMDB."""
    yt_vids = [v for v in (videos_list or []) if v.get("site") == "YouTube" and v.get("key")]
    if not yt_vids:
        return None

    def _rank(v):
        vtype = (v.get("type") or "").lower()
        official = 1 if v.get("official") else 0
        type_score = 3 if vtype == "trailer" else (2 if vtype == "teaser" else 1)
        return (type_score, official)

    yt_vids.sort(key=_rank, reverse=True)
    return yt_vids[0]["key"]


def _fetch_tmdb_detail(mt, iid):
    d = tmdb_api_get(f"{mt}/{iid}?language=es-MX&append_to_response=videos") or {}
    yt_key = _pick_best_tmdb_video((d.get("videos") or {}).get("results"))

    if not d.get("overview") or not yt_key:
        d_es = tmdb_api_get(f"{mt}/{iid}?language=es-ES&append_to_response=videos") or {}
        if not d.get("overview") and d_es.get("overview"):
            d["overview"] = d_es["overview"]
        if not d.get("title") and d_es.get("title"):
            d["title"] = d_es["title"]
        if not d.get("name") and d_es.get("name"):
            d["name"] = d_es["name"]
        if not yt_key:
            yt_key = _pick_best_tmdb_video((d_es.get("videos") or {}).get("results"))

    if not d.get("poster_path") or not d.get("backdrop_path") or not d.get("overview") or not yt_key:
        d_en = tmdb_api_get(f"{mt}/{iid}?language=en-US&append_to_response=videos") or {}
        for field in ("poster_path", "backdrop_path", "overview"):
            if not d.get(field) and d_en.get(field):
                d[field] = d_en[field]
        if not yt_key:
            yt_key = _pick_best_tmdb_video((d_en.get("videos") or {}).get("results"))

    d["_tmdb_youtube_id"] = yt_key
    return d


def _score_tmdb_candidate(cand, query_title, expected_year=None, prefer_recent=False):
    pop = float(cand.get("popularity") or 0)
    votes = float(cand.get("vote_count") or 0)
    score = pop + min(votes, 2000) * 0.05

    date_str = cand.get("release_date") or cand.get("first_air_date") or ""
    yr = int(date_str[:4]) if len(date_str) >= 4 and date_str[:4].isdigit() else None

    if expected_year and yr:
        diff = abs(yr - int(expected_year))
        if diff == 0:
            score += 500
        elif diff == 1:
            score += 250
        elif diff >= 5:
            score -= 200

    if prefer_recent and yr:
        if yr >= 2024:
            score += 120
        elif yr >= 2020:
            score += 40
        elif yr < 2010:
            score -= 40

    q_norm = re.sub(r'[^\w\s]', '', query_title.lower()).strip()
    cand_titles = [
        cand.get("title") or "",
        cand.get("original_title") or "",
        cand.get("name") or "",
        cand.get("original_name") or "",
    ]
    for ct in cand_titles:
        c_norm = re.sub(r'[^\w\s]', '', ct.lower()).strip()
        if c_norm == q_norm:
            score += 150
            break
    if cand.get("poster_path"):
        score += 30
    return score


def get_tmdb_info(item, expected_media_type=None, expected_year=None, tmdb_id=None, prefer_recent=False, allow_unreleased=True):
    if isinstance(item, dict):
        title = item.get("title", "").strip()
        expected_media_type = expected_media_type or item.get("media_type") or item.get("type")
        expected_year = expected_year or item.get("year")
        tmdb_id = tmdb_id or item.get("tmdb_id")
        tmdb_path = item.get("tmdb_path")
    else:
        title = str(item).strip()
        tmdb_path = None

    if expected_media_type:
        em = str(expected_media_type).lower()
        if em in ("movie", "película", "pelicula"):
            expected_media_type = "movie"
        elif em in ("tv", "show", "serie", "series"):
            expected_media_type = "tv"
        else:
            expected_media_type = None

    if tmdb_path and not tmdb_id:
        parts = tmdb_path.split("/")
        if len(parts) >= 2:
            expected_media_type = parts[0]
            tmdb_id = parts[1].split("-")[0]

    det = None
    m_type = None

    try:
        if tmdb_id and expected_media_type:
            d = _fetch_tmdb_detail(expected_media_type, tmdb_id)
            if d and d.get("id"):
                det = d
                m_type = expected_media_type

        if not det:
            q = urllib.parse.quote(title)
            endpoints = []
            if expected_media_type in ("movie", "tv"):
                yr_param = ""
                if expected_year:
                    yr_key = "year" if expected_media_type == "movie" else "first_air_date_year"
                    yr_param = f"&{yr_key}={expected_year}"
                endpoints.append((expected_media_type, f"search/{expected_media_type}?query={q}&language=es-MX{yr_param}"))
                if yr_param:
                    endpoints.append((expected_media_type, f"search/{expected_media_type}?query={q}&language=es-MX"))
            else:
                endpoints.append((None, f"search/multi?query={q}&language=es-MX"))

            results = []
            for forced_mt, ep in endpoints:
                res = tmdb_api_get(ep) or {}
                cand_list = res.get("results", [])
                if forced_mt:
                    for c in cand_list:
                        c["media_type"] = forced_mt
                else:
                    cand_list = [c for c in cand_list if c.get("media_type") in ("movie", "tv")]
                if cand_list:
                    results = cand_list
                    break

            if not results:
                clean_t = re.sub(r'[^\w\s]', '', title)
                ep = f"search/{expected_media_type}?query={urllib.parse.quote(clean_t)}&language=es-MX" if expected_media_type in ("movie", "tv") else f"search/multi?query={urllib.parse.quote(clean_t)}&language=es-MX"
                res = tmdb_api_get(ep) or {}
                results = res.get("results", [])
                if expected_media_type in ("movie", "tv"):
                    for c in results:
                        c["media_type"] = expected_media_type
                else:
                    results = [c for c in results if c.get("media_type") in ("movie", "tv")]

            if results:
                results.sort(
                    key=lambda c: _score_tmdb_candidate(c, title, expected_year=expected_year, prefer_recent=prefer_recent),
                    reverse=True
                )
                for best in results[:3]:
                    try:
                        d = _fetch_tmdb_detail(best["media_type"], best["id"])
                        if d.get("poster_path") and d.get("overview"):
                            det = d
                            m_type = best["media_type"]
                            break
                    except Exception:
                        pass
                if not det:
                    best = results[0]
                    det = _fetch_tmdb_detail(best["media_type"], best["id"])
                    m_type = best["media_type"]

    except Exception as e:
        print(f"  [TMDB Error para '{title}']: {e}")

    if not det or not m_type or not det.get("poster_path"):
        return None

    date_str = det.get("release_date") or det.get("first_air_date") or ""
    if not allow_unreleased and date_str:
        if date_str > date.today().isoformat():
            print(f"  [Omitido por no estrenado aún ({date_str})]: '{title}'")
            return None

    year = date_str[:4] if len(date_str) >= 4 else "2026"
    cur_media_type = "SERIE" if m_type == "tv" else "PELÍCULA"
    display_title = det.get("title") or det.get("name") or title
    poster_url = f"https://image.tmdb.org/t/p/w342{det['poster_path']}"
    backdrop_url = f"https://image.tmdb.org/t/p/w780{det['backdrop_path']}" if det.get("backdrop_path") else f"https://image.tmdb.org/t/p/w500{det['poster_path']}"
    overview = (det.get("overview") or "").strip()

    if m_type == "movie":
        rt = det.get("runtime") or 0
        if rt:
            h, m = divmod(rt, 60)
            cur_extra_info = f"{h}h {m}m" if h else f"{m}m"
        else:
            cur_extra_info = "1h 45m"
    else:
        seasons = det.get("number_of_seasons") or 0
        episodes = det.get("number_of_episodes") or 0
        ep_runtimes = det.get("episode_run_time") or []
        rt_val = next((int(x) for x in ep_runtimes if 15 <= int(x) <= 150), None)
        parts = []
        if det.get("type") == "Miniseries":
            parts.append("Miniserie")
        elif seasons:
            parts.append(f"{seasons} Temporada{'s' if seasons > 1 else ''}")
        if episodes:
            parts.append(f"{episodes} cap.")
        parts.append(f"{rt_val}m" if rt_val else "45m")
        cur_extra_info = " • ".join(parts)

    if not overview:
        overview = f"Descubre los detalles y la historia de {display_title}."

    return {
        "tmdb_id": f"{m_type}:{det.get('id')}",
        "title": display_title,
        "subtitle": f"{cur_media_type} • {year} • {cur_extra_info}",
        "media_type": cur_media_type,
        "year": year,
        "extra_info": cur_extra_info,
        "poster_url": poster_url,
        "backdrop_url": backdrop_url,
        "overview": overview,
        "tmdb_youtube_id": det.get("_tmdb_youtube_id"),
    }


def is_youtube_video_playable(video_id):
    """Chequeo rápido via oEmbed (1 request, ~0.2s): si oEmbed devuelve 200, el video es embeddable."""
    try:
        oembed_url = f"https://www.youtube.com/oembed?url=https://www.youtube.com/watch?v={video_id}&format=json"
        req = urllib.request.Request(oembed_url, headers=HEADERS)
        with urllib.request.urlopen(req, timeout=4) as res:
            return res.status == 200
    except Exception:
        return False


def get_youtube_trailer_id(title, year=None, media_type=None, tmdb_youtube_id=None):
    # 1. Prioridad máxima: tráiler oficial devuelto por TMDB (instantáneo y 100% oficial)
    if tmdb_youtube_id and is_youtube_video_playable(tmdb_youtube_id):
        return tmdb_youtube_id

    # 2. Fallback rápido en YouTube Search
    yr_str = f" {year}" if year else ""
    queries = [
        f"{title}{yr_str} trailer oficial español latino",
        f"{title}{yr_str} official trailer",
    ]
    seen = set()
    for query in queries:
        url = f"https://www.youtube.com/results?search_query={urllib.parse.quote(query)}"
        try:
            req = urllib.request.Request(url, headers=HEADERS)
            html = urllib.request.urlopen(req, timeout=6).read().decode('utf-8', errors='ignore')
            vids = re.findall(r'"videoId":"([a-zA-Z0-9_-]{11})"', html)
            for vid in vids[:4]:
                if vid in seen:
                    continue
                seen.add(vid)
                if is_youtube_video_playable(vid):
                    return vid
        except Exception as e:
            print(f"  [YT Error para '{title}']: {e}")
    return None


def fetch_tudum_netflix_ar():
    def _scrape(url, media_type):
        items = []
        try:
            req = urllib.request.Request(url, headers=HEADERS)
            try:
                res = urllib.request.urlopen(req, timeout=12)
                html = res.read().decode('utf-8', errors='ignore')
            except http.client.IncompleteRead as e:
                html = e.partial.decode('utf-8', errors='ignore')

            button_titles = re.findall(r'<td[^>]*class="title"[^>]*>.*?<button>([^<]+)</button>', html, re.DOTALL)
            if not button_titles:
                button_titles = re.findall(r'data-uia="top10-card-logo"[^>]*><img [^>]*alt="([^"]+)"', html)

            seen = set()
            for t in button_titles:
                clean = re.sub(r': Temporada \d+|: Miniserie|: Parte \d+', '', t).strip()
                if clean and clean.lower() not in seen and not clean.startswith("Top 10"):
                    seen.add(clean.lower())
                    items.append({"title": clean, "media_type": media_type, "prefer_recent": True})
                if len(items) >= 10:
                    break
        except Exception as e:
            print(f"  [Tudum Error para {url}]: {e}")
        return items

    print("  [Scraping Netflix Tudum Argentina (10 Películas + 10 Series) en vivo...]")
    movies = _scrape("https://www.netflix.com/tudum/top10/es/argentina", "movie")
    series = _scrape("https://www.netflix.com/tudum/top10/es/argentina/tv", "tv")
    return movies + series


JUSTWATCH_PROVIDERS = {
    "Top 10 Disney+": "dnp",
    "Top 10 Prime Video": "prv",
    "Top 10 Max": "mxx",
    "Top 10 Apple TV+": "atp",
}


def fetch_justwatch_ar_trending(category_name, package_code):
    print(f"  [JustWatch GraphQL AR TRENDING (FLATRATE) para '{category_name}' ({package_code})...]")
    url = "https://apis.justwatch.com/graphql"
    headers = {
        "Content-Type": "application/json",
        "User-Agent": HEADERS["User-Agent"],
        "Origin": "https://www.justwatch.com",
        "Referer": "https://www.justwatch.com/",
    }
    query = """
    query GetPopular($country: Country!, $language: Language!, $first: Int!, $filter: TitleFilter, $sortBy: PopularTitlesSorting!) {
      popularTitles(country: $country, first: $first, filter: $filter, sortBy: $sortBy) {
        edges {
          node {
            objectType
            content(country: $country, language: $language) {
              title
              originalReleaseYear
              externalIds {
                tmdbId
              }
            }
          }
        }
      }
    }
    """

    def _query_type(obj_type, count):
        variables = {
            "country": "AR",
            "language": "es",
            "first": count,
            "sortBy": "TRENDING",
            "filter": {
                "packages": [package_code],
                "monetizationTypes": ["FLATRATE"],
                "objectTypes": [obj_type],
            },
        }
        req = urllib.request.Request(
            url,
            data=json.dumps({"query": query, "variables": variables}).encode('utf-8'),
            headers=headers,
        )
        res = json.loads(urllib.request.urlopen(req, timeout=12).read().decode('utf-8'))
        edges = (res.get("data") or {}).get("popularTitles", {}).get("edges", [])
        out = []
        cur_yr = date.today().year
        for e in edges:
            node = e.get("node") or {}
            c = node.get("content") or {}
            rel_yr = c.get("originalReleaseYear")
            if rel_yr and int(rel_yr) > cur_yr:
                continue
            ext = c.get("externalIds") or {}
            mt = "movie" if node.get("objectType") == "MOVIE" else "tv"
            out.append({
                "title": (c.get("title") or "").strip(),
                "media_type": mt,
                "year": rel_yr,
                "tmdb_id": ext.get("tmdbId"),
            })
        return out

    try:
        movies = _query_type("MOVIE", 8)
        shows = _query_type("SHOW", 8)
        combined = []
        seen_ids = set()
        for pair in zip(movies[:5], shows[:5]):
            for it in pair:
                key = f"{it['media_type']}:{it.get('tmdb_id') or it['title'].lower()}"
                if key not in seen_ids:
                    seen_ids.add(key)
                    combined.append(it)
        for it in movies[5:] + shows[5:]:
            if len(combined) >= 12:
                break
            key = f"{it['media_type']}:{it.get('tmdb_id') or it['title'].lower()}"
            if key not in seen_ids:
                seen_ids.add(key)
                combined.append(it)
        return combined
    except Exception as e:
        print(f"  [JustWatch GraphQL Error para {package_code}]: {e}")
        return []
