import json
import os
import random
import re
import subprocess
import sys
import time
import urllib.request
from datetime import datetime, timedelta

if hasattr(sys.stdout, 'reconfigure'):
    sys.stdout.reconfigure(encoding='utf-8')

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from catalog_utils import (
    HEADERS,
    load_env_var,
    call_gemini_api,
    load_user_preferences,
    get_tmdb_info,
    get_youtube_trailer_id,
    is_youtube_video_playable,
)

GENERIC_POSTERS = (
    'gp31EwMH5D2bftOjscwkgTmoLAB',
    'tzMTmzIslvpnXG2ifAl9ZAnlIdx',
)

DEFAULT_REDDIT_TITLES = [
    "Slow Horses", "Silo", "El Reino", "El encargado", "Severance",
    "La sociedad de la nieve", "Duna: Parte dos", "Oppenheimer",
    "Knives Out", "El robo del siglo", "Mare of Easttown", "Ripley"
]


def is_valid_catalog_item(item):
    if not isinstance(item, dict):
        return False
    p_url = item.get('poster_url', '') or ''
    ov = item.get('overview', '') or ''
    if not p_url or any(g in p_url for g in GENERIC_POSTERS):
        return False
    if not ov or ov.startswith("Sigue la historia y los eventos de") or ov.startswith("Disfruta de "):
        return False
    return True


def fetch_titles_from_reddit(limit=25):
    titles = []
    seen = set()

    def _add(t):
        clean = (t or "").strip()
        k = re.sub(r'[^\w\s]', '', clean.lower()).strip()
        if clean and k and k not in seen:
            seen.add(k)
            titles.append(clean)

    try:
        wp_url = "https://raw.githubusercontent.com/todout/fondos-projectivy/wallpapers/wallpapers.json"
        req = urllib.request.Request(wp_url, headers=HEADERS)
        wp_data = json.loads(urllib.request.urlopen(req, timeout=10).read().decode('utf-8'))
        for entry in wp_data:
            _add(entry.get("title"))
        if titles:
            print(f"  [Obtenidos {len(titles)} títulos desde wallpapers.json]")
    except Exception as e:
        print("  [Advertencia wallpapers.json]:", e)

    if len(titles) < limit:
        try:
            import praw
            cid = load_env_var("REDDIT_CLIENT_ID")
            csec = load_env_var("REDDIT_CLIENT_SECRET")
            ruser = load_env_var("REDDIT_USERNAME")
            rpass = load_env_var("REDDIT_PASSWORD")
            if cid and csec and ruser and rpass:
                reddit = praw.Reddit(
                    client_id=cid,
                    client_secret=csec,
                    username=ruser,
                    password=rpass,
                    user_agent="trailers-projectivy/2.0",
                )
                for sub in reddit.subreddit("IMDB_esp").new(limit=limit * 2):
                    clean_title = re.sub(r'\[.*?\]', '', sub.title or '').strip()
                    _add(clean_title)
                    if len(titles) >= limit:
                        break
                print(f"  [Total {len(titles)} títulos tras consultar r/IMDB_esp via PRAW]")
        except Exception as e:
            print("  [Advertencia PRAW Reddit]:", e)

    if not titles:
        print("  [Usando lista de respaldo para r/IMDB_esp]")
        titles = DEFAULT_REDDIT_TITLES[:limit]

    return titles[:limit]


def get_gemini_recommendation_candidates(recently_shown):
    likes, dislikes, all_rated = load_user_preferences()
    likes_txt = "\n".join("- " + x for x in likes) if likes else "Ninguno especificado"
    dislikes_txt = "\n".join("- " + x for x in dislikes) if dislikes else "Terror, gore"
    all_rated_txt = ", ".join(all_rated) if all_rated else "Ninguno"
    recent_shown_txt = ", ".join(recently_shown[:35]) if recently_shown else "Ninguno"

    prompt = f"""Eres un recomendador experto de cine y series de TV en español.
Basándote estrictamente en el perfil de gustos del usuario:

PELÍCULAS FAVORITAS DE REFERENCIA:
- Tiempo de valientes (2005, Damián Szifron - Comedia, Crimen, Misterio, Buddy Movie)
- Nueve reinas (2000 - Crimen, Suspenso, Estafa inteligente)

CONTENIDO QUE LE ENCANTA (LIKES):
{likes_txt}

CONTENIDO QUE NO LE GUSTA (DISLIKES - EVITAR ESTRICTAMENTE, NADA DE TERROR):
{dislikes_txt}

TÍTULOS YA VISTOS O EVALUADOS (NO RECOMENDAR):
{all_rated_txt}

TÍTULOS MOSTRADOS EN LOS ÚLTIMOS DÍAS (variar para que no sea siempre lo mismo — al menos 18 de los 24 títulos deben ser distintos a estos; puedes conservar 2 o 3 joyas si encajan perfecto):
{recent_shown_txt}

Genera EXACTAMENTE 24 recomendaciones únicas en español:
- 12 títulos RECIENTES (estrenados entre 2021 y 2026).
- 12 títulos de CUALQUIER ÉPOCA / CLÁSICOS QUE ENCAJEN CON SUS GUSTOS (comedia inteligente, intriga, suspenso, hechos reales, buddy movie, cine/series de Argentina, España o Hollywood de calidad).

Responde ÚNICAMENTE con un objeto JSON válido (sin texto adicional ni markdown) con este esquema exacto:
{{
  "recent": [{{"title": "Título", "type": "movie" o "tv", "year": 2024}}, ...],
  "any_year": [{{"title": "Título", "type": "movie" o "tv", "year": 2012}}, ...]
}}"""

    text = call_gemini_api(prompt, timeout=45)
    if not text:
        return None, None
    try:
        match = re.search(r'\{.*\}', text, re.DOTALL)
        if match:
            parsed = json.loads(match.group(0))
            recent = parsed.get("recent", [])
            any_year = parsed.get("any_year", [])
            if isinstance(recent, list) and isinstance(any_year, list) and len(recent) >= 5:
                print(f"  [Gemini AI] ¡Éxito! {len(recent)} recientes + {len(any_year)} variados basados en gustos reales.")
                return recent, any_year
    except Exception as e:
        print(f"  [Gemini AI Parse Error]: {e}")
    return None, None


def get_personalized_recommendations(existing_catalog=None):
    log_path = os.path.join(os.path.dirname(__file__), 'recommendations_log.json')
    if os.path.exists(log_path):
        try:
            with open(log_path, 'r', encoding='utf-8') as f:
                log_data = json.load(f)
        except Exception:
            log_data = {"recommendations": {}}
    else:
        log_data = {"recommendations": {}}

    rec_log = log_data.get("recommendations", {})

    # Títulos recomendados en los últimos 7 días para promover rotación fresca
    cutoff = (datetime.now() - timedelta(days=7)).strftime('%Y-%m-%d')
    recently_shown = []
    for k, entry in rec_log.items():
        if isinstance(entry, dict) and (entry.get("last_recommended") or "") >= cutoff:
            t_name = (entry.get("item") or {}).get("title") or k
            recently_shown.append(t_name)

    existing_items_map = {}
    if existing_catalog and 'rows' in existing_catalog:
        for row in existing_catalog['rows']:
            for item in row.get('items', []):
                if not is_valid_catalog_item(item):
                    continue
                t_key = (item.get('title') or '').strip().lower()
                if t_key:
                    existing_items_map[t_key] = item
                if item.get('tmdb_id'):
                    existing_items_map[item['tmdb_id']] = item

    gem_recent, gem_any = get_gemini_recommendation_candidates(recently_shown)

    if gem_recent and gem_any:
        recent_candidates = gem_recent
        free_candidates = gem_any
    else:
        print("  [Recomendado para Ti] Fallback de respaldo con orden dinámico...")
        backup_recent = [
            {"title": "Los renglones torcidos de Dios", "type": "movie", "year": 2022},
            {"title": "Bellas Artes", "type": "tv", "year": 2024},
            {"title": "El Reino", "type": "tv", "year": 2021},
            {"title": "La sociedad de la nieve", "type": "movie", "year": 2023},
            {"title": "Sugar", "type": "tv", "year": 2024},
            {"title": "Severance", "type": "tv", "year": 2022},
            {"title": "Oppenheimer", "type": "movie", "year": 2023},
            {"title": "Duna: Parte dos", "type": "movie", "year": 2024},
            {"title": "Slow Horses", "type": "tv", "year": 2022},
            {"title": "El encargado", "type": "tv", "year": 2022},
        ]
        backup_free = [
            {"title": "Knives Out", "type": "movie", "year": 2019},
            {"title": "La noche de 12 años", "type": "movie", "year": 2018},
            {"title": "El jardín de bronce", "type": "tv", "year": 2017},
            {"title": "El lobo de Wall Street", "type": "movie", "year": 2013},
            {"title": "Huye", "type": "movie", "year": 2017},
            {"title": "Ford v Ferrari", "type": "movie", "year": 2019},
            {"title": "El irlandés", "type": "movie", "year": 2019},
            {"title": "Contratiempo", "type": "movie", "year": 2016},
            {"title": "El secreto de sus ojos", "type": "movie", "year": 2009},
            {"title": "Relatos salvajes", "type": "movie", "year": 2014},
        ]
        random.shuffle(backup_recent)
        random.shuffle(backup_free)
        recent_candidates = backup_recent
        free_candidates = backup_free

    _, _, all_rated = load_user_preferences()
    rated_norm = {re.sub(r'[^\w\s]', '', t.lower()).strip() for t in all_rated}

    today_str = time.strftime('%Y-%m-%d')
    used_tmdb = set()
    used_titles = set()

    def resolve_item(cand):
        title_str = cand["title"].strip() if isinstance(cand, dict) else str(cand).strip()
        t_clean = title_str.lower()
        t_norm = re.sub(r'[^\w\s]', '', t_clean).strip()
        if not t_norm or t_norm in rated_norm or t_norm in used_titles:
            return None

        tmdb = get_tmdb_info(cand)
        if not tmdb:
            return None

        tid = tmdb["tmdb_id"]
        if tid in used_tmdb:
            return None

        # Reutilizar youtube_id si ya existe en catálogo o en rec_log
        yt_id = None
        cached = existing_items_map.get(tid) or existing_items_map.get(t_clean)
        if cached and cached.get("youtube_id"):
            yt_id = cached["youtube_id"]
        elif t_clean in rec_log and isinstance(rec_log[t_clean], dict):
            prev_it = rec_log[t_clean].get("item") or {}
            if prev_it.get("youtube_id") and prev_it.get("tmdb_id") == tid:
                yt_id = prev_it["youtube_id"]

        if not yt_id:
            yt_id = get_youtube_trailer_id(tmdb["title"], year=tmdb["year"], media_type=tmdb["media_type"])
            time.sleep(0.15)

        if not yt_id:
            print(f"  [Recomendado para Ti] Sin tráiler reproducible para '{tmdb['title']}', descartado.")
            return None

        item_final = {
            "tmdb_id": tid,
            "title": tmdb["title"],
            "subtitle": tmdb["subtitle"],
            "media_type": tmdb["media_type"],
            "year": tmdb["year"],
            "extra_info": tmdb["extra_info"],
            "poster_url": tmdb["poster_url"],
            "backdrop_url": tmdb["backdrop_url"],
            "overview": tmdb["overview"],
            "youtube_id": yt_id,
            "trailer_url": f"https://www.youtube.com/watch?v={yt_id}",
            "provider": "Recomendado para Ti",
        }

        rec_log[t_clean] = {
            "count": rec_log.get(t_clean, {}).get("count", 0) + 1,
            "last_recommended": today_str,
            "item": item_final,
        }
        used_tmdb.add(tid)
        used_titles.add(t_norm)
        used_titles.add(re.sub(r'[^\w\s]', '', tmdb["title"].lower()).strip())
        print(f"  + [Rec] {tmdb['title']} ({tmdb['year']}) [{tmdb['media_type']}] -> {yt_id}")
        return item_final

    recent_items = []
    overflow_items = []
    for c in recent_candidates:
        it = resolve_item(c)
        if not it:
            continue
        yr = int(it["year"]) if str(it.get("year", "")).isdigit() else 2025
        if yr >= 2020 and len(recent_items) < 10:
            recent_items.append(it)
        else:
            overflow_items.append(it)
        if len(recent_items) >= 10:
            break

    free_items = []
    for c in free_candidates:
        if len(free_items) >= 10:
            break
        it = resolve_item(c)
        if it:
            free_items.append(it)

    for it in overflow_items:
        if len(recent_items) + len(free_items) >= 20:
            break
        free_items.append(it)

    rec_items = recent_items + free_items

    log_data["recommendations"] = rec_log
    try:
        with open(log_path, 'w', encoding='utf-8') as f:
            json.dump(log_data, f, ensure_ascii=False, indent=2)
        print(f"  [Historial Log] Guardado en '{log_path}' ({len(rec_items)} ítems hoy).")
    except Exception as e:
        print("  [Error guardando log de recomendaciones]:", e)

    return rec_items


def update_catalog_with_reddit_items(custom_titles=None, push_to_git=False):
    json_path = 'app/src/main/assets/trailers.json'
    if not os.path.exists(json_path):
        json_path = os.path.join(os.path.dirname(__file__), '../app/src/main/assets/trailers.json')

    try:
        with open(json_path, 'r', encoding='utf-8') as f:
            catalog = json.load(f)
    except Exception:
        catalog = {"rows": []}

    rows = catalog.get('rows', [])

    existing_reddit_items = []
    existing_items_map = {}
    for r in rows:
        if r.get('category') == "Últimos fondos de tu TV":
            existing_reddit_items = r.get('items', [])
            for item in existing_reddit_items:
                t_key = (item.get('title') or '').strip().lower()
                if t_key and is_valid_catalog_item(item):
                    existing_items_map[t_key] = item

    titles = custom_titles if custom_titles else fetch_titles_from_reddit(limit=25)
    print(f"Procesando {len(titles)} títulos para 'Últimos fondos de tu TV':")

    final_reddit_items = []
    processed_titles = set()
    processed_tmdb = set()

    for t in titles:
        t_key = t.strip().lower()
        t_norm = re.sub(r'[^\w\s]', '', t_key).strip()
        if not t_norm or t_norm in processed_titles:
            continue

        if t_key in existing_items_map and existing_items_map[t_key].get("tmdb_id"):
            ex = existing_items_map[t_key]
            if ex["tmdb_id"] not in processed_tmdb:
                print(f"  [Reutilizando]: '{t}'")
                final_reddit_items.append(ex)
                processed_titles.add(t_norm)
                processed_tmdb.add(ex["tmdb_id"])
            continue

        tmdb = get_tmdb_info(t, prefer_recent=True)
        if not tmdb or not is_valid_catalog_item(tmdb):
            print(f"  [Descartado sin TMDB válido]: '{t}'")
            continue

        if tmdb["tmdb_id"] in processed_tmdb:
            print(f"  [Duplicado omitido por TMDB ID {tmdb['tmdb_id']}]: '{t}' == '{tmdb['title']}'")
            continue

        yt_id = None
        if t_key in existing_items_map and existing_items_map[t_key].get("youtube_id"):
            yt_id = existing_items_map[t_key]["youtube_id"]
        else:
            yt_id = get_youtube_trailer_id(tmdb["title"], year=tmdb["year"], media_type=tmdb["media_type"])
            time.sleep(0.15)

        if not yt_id:
            print(f"  [Descartado sin tráiler reproducible]: '{t}'")
            continue

        item = {
            "tmdb_id": tmdb["tmdb_id"],
            "title": tmdb["title"],
            "subtitle": tmdb["subtitle"],
            "media_type": tmdb["media_type"],
            "year": tmdb["year"],
            "extra_info": tmdb["extra_info"],
            "poster_url": tmdb["poster_url"],
            "backdrop_url": tmdb["backdrop_url"],
            "overview": tmdb["overview"],
            "youtube_id": yt_id,
            "trailer_url": f"https://www.youtube.com/watch?v={yt_id}",
            "provider": "Reddit r/IMDB_esp",
        }
        final_reddit_items.append(item)
        processed_titles.add(t_norm)
        processed_titles.add(re.sub(r'[^\w\s]', '', tmdb["title"].lower()).strip())
        processed_tmdb.add(tmdb["tmdb_id"])
        print(f"  + [Fondo] {tmdb['title']} ({tmdb['year']}) [{tmdb['media_type']}] -> {yt_id}")

    for item in existing_reddit_items:
        if len(final_reddit_items) >= 25:
            break
        t_norm = re.sub(r'[^\w\s]', '', (item.get('title') or '').lower()).strip()
        tid = item.get('tmdb_id')
        if t_norm and t_norm not in processed_titles and (not tid or tid not in processed_tmdb) and is_valid_catalog_item(item):
            final_reddit_items.append(item)
            processed_titles.add(t_norm)
            if tid:
                processed_tmdb.add(tid)

    filtered_rows = [
        r for r in rows
        if r.get('category') not in [
            "Fondos del Día (Reddit r/IMDB_esp)",
            "Recomendaciones del día",
            "Últimos Fondos (r/IMDB_esp)",
            "Últimos fondos de tu TV",
            "Recomendado para Ti",
        ]
    ]

    reddit_category = {"category": "Últimos fondos de tu TV", "items": final_reddit_items[:25]}
    rec_items = get_personalized_recommendations(catalog)
    rec_category = {"category": "Recomendado para Ti", "items": rec_items}

    new_rows = [reddit_category, rec_category] + filtered_rows
    with open(json_path, 'w', encoding='utf-8') as f:
        json.dump({"rows": new_rows}, f, ensure_ascii=False, indent=2)

    print(f"\n[ÉXITO] Actualizado '{json_path}' con Fondos del Día y Recomendaciones personalizadas.")

    if push_to_git:
        try:
            print("Subiendo cambios a GitHub...")
            subprocess.run(["git", "add", json_path, "scripts/recommendations_log.json"], check=True)
            subprocess.run(["git", "commit", "-m", "Auto-update Fondos y Recomendaciones para Ti 4:15AM"], check=True)
            subprocess.run(["git", "push"], check=True)
            print("[ÉXITO] Cambios subidos a GitHub correctamente.")
        except Exception as e:
            print("[Error en Git Push]:", e)


if __name__ == '__main__':
    args = sys.argv[1:]
    do_push = "--push" in args
    custom_titles = [a for a in args if a != "--push"]
    update_catalog_with_reddit_items(custom_titles if custom_titles else None, push_to_git=do_push)
