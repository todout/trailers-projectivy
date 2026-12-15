import json
import os
import re
import subprocess
import sys
import time

if hasattr(sys.stdout, 'reconfigure'):
    sys.stdout.reconfigure(encoding='utf-8')

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from catalog_utils import (
    call_gemini_api,
    load_user_preferences,
    get_tmdb_info,
    get_youtube_trailer_id,
    is_youtube_video_playable,
    fetch_tudum_netflix_ar,
    fetch_justwatch_ar_trending,
    JUSTWATCH_PROVIDERS,
)

# Categorías personalizadas por género (Gemini + gustos del usuario) y Top 10 reales por plataforma
WEEKLY_CATEGORIES = [
    "Top 10: Misterio, Intriga y Suspenso",
    "Top 10: Crimen, Policiales y Thrillers",
    "Top 10: Basadas en hechos reales",
    "Top 10: Habladas en Español (Latam y España)",
    "Top 10 Netflix",
    "Top 10 Disney+",
    "Top 10 Prime Video",
    "Top 10 Max",
    "Top 10 Apple TV+",
]

FALLBACK_CATALOG = {
    "Top 10: Misterio, Intriga y Suspenso": [
        {"title": "Sugar", "type": "tv", "year": 2024},
        {"title": "Presunto inocente", "type": "tv", "year": 2024},
        {"title": "Severance", "type": "tv", "year": 2022},
        {"title": "Knives Out", "type": "movie", "year": 2019},
        {"title": "Los renglones torcidos de Dios", "type": "movie", "year": 2022},
        {"title": "El secreto de sus ojos", "type": "movie", "year": 2009},
        {"title": "Contratiempo", "type": "movie", "year": 2016},
        {"title": "La isla siniestra", "type": "movie", "year": 2010},
        {"title": "Prisioneros", "type": "movie", "year": 2013},
        {"title": "Perdida", "type": "movie", "year": 2014},
    ],
    "Top 10: Crimen, Policiales y Thrillers": [
        {"title": "El Pingüino", "type": "tv", "year": 2024},
        {"title": "Mare of Easttown", "type": "tv", "year": 2021},
        {"title": "Slow Horses", "type": "tv", "year": 2022},
        {"title": "Rebel Ridge", "type": "movie", "year": 2024},
        {"title": "Ripley", "type": "tv", "year": 2024},
        {"title": "El robo del siglo", "type": "movie", "year": 2020},
        {"title": "El asesino", "type": "movie", "year": 2023},
        {"title": "The Batman", "type": "movie", "year": 2022},
        {"title": "True Detective", "type": "tv", "year": 2014},
        {"title": "Zodiaco", "type": "movie", "year": 2007},
    ],
    "Top 10: Basadas en hechos reales": [
        {"title": "Oppenheimer", "type": "movie", "year": 2023},
        {"title": "La sociedad de la nieve", "type": "movie", "year": 2023},
        {"title": "Chernobyl", "type": "tv", "year": 2019},
        {"title": "Ford v Ferrari", "type": "movie", "year": 2019},
        {"title": "Los asesinos de la luna", "type": "movie", "year": 2023},
        {"title": "El caso Asunta", "type": "tv", "year": 2024},
        {"title": "El precio de la verdad", "type": "movie", "year": 2019},
        {"title": "El clan de hierro", "type": "movie", "year": 2023},
        {"title": "Argentina, 1985", "type": "movie", "year": 2022},
        {"title": "El irlandés", "type": "movie", "year": 2019},
    ],
    "Top 10: Habladas en Español (Latam y España)": [
        {"title": "El Reino", "type": "tv", "year": 2021},
        {"title": "Reina Roja", "type": "tv", "year": 2024},
        {"title": "El jockey", "type": "movie", "year": 2024},
        {"title": "Descansar en paz", "type": "movie", "year": 2024},
        {"title": "El cuerpo en llamas", "type": "tv", "year": 2023},
        {"title": "El encargado", "type": "tv", "year": 2022},
        {"title": "El jardín de bronce", "type": "tv", "year": 2017},
        {"title": "La noche de 12 años", "type": "movie", "year": 2018},
        {"title": "Relatos salvajes", "type": "movie", "year": 2014},
        {"title": "El aura", "type": "movie", "year": 2005},
    ],
}


def query_gemini_personalized_genre(category_name, previous_titles, api_key=None):
    likes, dislikes, all_rated = load_user_preferences()
    likes_txt = "\n".join("- " + x for x in likes) if likes else "Suspenso inteligente, crimen, comedia ácida, cine argentino/español"
    dislikes_txt = "\n".join("- " + x for x in dislikes) if dislikes else "Terror, gore"
    rated_txt = ", ".join(all_rated) if all_rated else "Ninguno"
    prev_txt = ", ".join(previous_titles) if previous_titles else "Ninguno"

    prompt = f"""Eres un curador experto de cine y series en español.
Genera una lista PERSONALIZADA de exactamente 14 películas o series para la categoría: "{category_name}".

PERFIL DE GUSTOS DEL USUARIO:
- Referencias favoritas: Tiempo de valientes (2005, Damián Szifron), Nueve reinas (2000).
- Le encanta (LIKES):
{likes_txt}
- Evitar estrictamente (DISLIKES y NADA de terror/horror):
{dislikes_txt}
- Ya vistos/evaluados (NO incluir): {rated_txt}

ROTACIÓN:
- La semana pasada esta categoría mostró: {prev_txt}
- Renueva al menos 10 de los 14 títulos con propuestas frescas y variadas (puedes conservar 1 o 2 títulos sobresalientes si encajan muy bien, pero prioriza variedad real entre clásicos brillantes y títulos recientes 2021-2026).

Responde ÚNICAMENTE con un array JSON válido (sin markdown ni texto extra) donde cada elemento tenga exactamente:
{{"title": "Título en español", "type": "movie" o "tv", "year": 2024}}"""

    text = call_gemini_api(prompt, api_key=api_key, timeout=40)
    if not text:
        return None
    try:
        match = re.search(r'\[.*\]', text, re.DOTALL)
        if match:
            parsed = json.loads(match.group(0))
            if isinstance(parsed, list) and len(parsed) >= 6:
                print(f"  [Gemini Personalizado] OK: {len(parsed)} candidatos para '{category_name}'")
                return parsed
    except Exception as e:
        print(f"  [Gemini Parse Error '{category_name}']: {e}")
    return None


def run_weekly_update(gemini_api_key=None, push_to_git=False):
    print("=== INICIANDO ACTUALIZACIÓN SEMANAL (TOP 10 REALES + GÉNEROS PERSONALIZADOS) ===")

    json_path = 'app/src/main/assets/trailers.json'
    if not os.path.exists(json_path):
        json_path = os.path.join(os.path.dirname(__file__), '../app/src/main/assets/trailers.json')

    reddit_category = None
    rec_category = None
    prev_cat_titles = {}
    cached_by_tmdb = {}
    cached_by_title = {}

    try:
        with open(json_path, 'r', encoding='utf-8') as f:
            catalog = json.load(f)
        for row in catalog.get('rows', []):
            cat = row.get('category', '')
            if not reddit_category and cat in [
                "Últimos fondos de tu TV",
                "Últimos Fondos (r/IMDB_esp)",
                "Recomendaciones del día",
                "Fondos del Día (Reddit r/IMDB_esp)",
            ]:
                row["category"] = "Últimos fondos de tu TV"
                reddit_category = row
            elif not rec_category and cat == "Recomendado para Ti":
                rec_category = row
            else:
                prev_cat_titles[cat] = [i.get('title', '') for i in row.get('items', []) if i.get('title')]

            for it in row.get('items', []):
                if it.get('youtube_id') and it.get('poster_url'):
                    if it.get('tmdb_id'):
                        cached_by_tmdb[it['tmdb_id']] = it
                    t_k = (it.get('title') or '').strip().lower()
                    if t_k:
                        cached_by_title[t_k] = it
    except Exception as e:
        print(f"  [Aviso leyendo catálogo previo]: {e}")

    new_rows = []
    if reddit_category:
        new_rows.append(reddit_category)
    if rec_category:
        new_rows.append(rec_category)

    for cat_name in WEEKLY_CATEGORIES:
        print(f"\n--- Procesando Categoría Semanal: '{cat_name}' ---")
        is_platform = not cat_name.startswith("Top 10:")
        target_count = 20 if cat_name == "Top 10 Netflix" else 10

        candidates = None
        if cat_name == "Top 10 Netflix":
            candidates = fetch_tudum_netflix_ar()
        elif cat_name in JUSTWATCH_PROVIDERS:
            candidates = fetch_justwatch_ar_trending(cat_name, JUSTWATCH_PROVIDERS[cat_name])
        else:
            candidates = query_gemini_personalized_genre(
                cat_name,
                prev_cat_titles.get(cat_name, []),
                api_key=gemini_api_key,
            )

        if not candidates:
            print(f"  [Fallback] Usando respaldo para '{cat_name}'")
            candidates = FALLBACK_CATALOG.get(cat_name, [])

        items = []
        seen_tmdb = set()

        for cand in candidates:
            if len(items) >= target_count:
                break

            tmdb = get_tmdb_info(
                cand,
                prefer_recent=cand.get("prefer_recent", False) if isinstance(cand, dict) else False,
                allow_unreleased=not is_platform,
            )
            if not tmdb:
                print(f"  [AVISO] Sin TMDB válido para '{cand}', omitiendo...")
                continue

            tid = tmdb["tmdb_id"]
            if tid in seen_tmdb:
                continue

            # Reutilizar youtube_id si ya está en caché y sigue siendo reproducible
            yt_id = None
            cached = cached_by_tmdb.get(tid)
            if cached and cached.get("youtube_id"):
                yt_id = cached["youtube_id"]
            else:
                yt_id = get_youtube_trailer_id(tmdb["title"], year=tmdb["year"], media_type=tmdb["media_type"])

            if not yt_id:
                print(f"  [AVISO] Sin tráiler reproducible para '{tmdb['title']}', omitiendo...")
                continue

            seen_tmdb.add(tid)
            provider_label = cat_name.replace("Top 10 ", "").replace("Top 10: ", "")
            item_obj = {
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
                "provider": provider_label,
            }
            items.append(item_obj)
            cached_by_tmdb[tid] = item_obj
            print(f"  + [{len(items):2d}] {tmdb['title']} ({tmdb['year']}) [{tmdb['media_type']}] -> {yt_id}")
            time.sleep(0.15)

        if items:
            new_rows.append({"category": cat_name, "items": items})

    updated_catalog = {"rows": new_rows}
    with open(json_path, 'w', encoding='utf-8') as f:
        json.dump(updated_catalog, f, ensure_ascii=False, indent=2)

    print(f"\n[ÉXITO] Catálogo semanal actualizado en '{json_path}' ({len(new_rows)} categorías).")

    if push_to_git:
        try:
            print("Subiendo catálogo semanal a GitHub...")
            subprocess.run(["git", "add", json_path], check=True)
            subprocess.run(["git", "commit", "-m", "Auto-update Catálogo Semanal (Top 10 reales + Gemini personalizado)"], check=True)
            subprocess.run(["git", "push"], check=True)
            print("[ÉXITO] Cambios semanales subidos a GitHub correctamente.")
        except Exception as e:
            print("[Error en Git Push]:", e)


if __name__ == '__main__':
    args = sys.argv[1:]
    do_push = "--push" in args
    g_key = None
    for arg in args:
        if arg.startswith("--gemini-key="):
            g_key = arg.split("=", 1)[1]
    run_weekly_update(gemini_api_key=g_key, push_to_git=do_push)
