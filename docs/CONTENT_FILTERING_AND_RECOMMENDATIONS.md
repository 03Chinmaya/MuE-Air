# Content Filtering & Recommendation Engine

MuE-Air enforces strict regional filtering and multi-layered content quality protection.

---

## 1. Indian & Regional Content Lock

The Home feed (Quick Picks, New Releases, Trending India, Albums & Singles, Community Playlists) strictly serves Indian and regional Indian music:

- **Supported Regional Languages**:
  - Hindi, Punjabi, Tamil, Telugu, Malayalam, Bhojpuri, Bengali, Kannada, Marathi, Gujarati, Odia, Assamese, Rajasthani, Haryanvi, Urdu.
- **Indic Script Detection**:
  - Regex detection across Unicode blocks `\u0900-\u0D7F` covering Devanagari, Gurmukhi, Bengali, Gujarati, Oriya, Tamil, Telugu, Kannada, and Malayalam.
- **Major Indian Labels**:
  - T-Series, Zee Music Company, Sony Music India, Saregama, Yash Raj Films (YRF), Speed Records, White Hill Music, Aditya Music, Lahari Music, Tips Official, Eros Now, Geet MP3, Desi Music Factory, Anand Audio, Divo, Think Music, Mango Music, Saga Music, Wave Music, Worldwide Records, etc.
- **Prominent Indian Artists**:
  - Across Bollywood, Punjabi Pop, South Indian Cinema, Bhojpuri, and Indian Indie: Arijit Singh, Shreya Ghoshal, Badshah, Diljit Dosanjh, Sidhu Moose Wala, Karan Aujla, AP Dhillon, Honey Singh, Anirudh Ravichander, A.R. Rahman, Pritam, Vishal Mishra, Jubin Nautiyal, B Praak, Sonu Nigam, Alka Yagnik, Kumar Sanu, Udit Narayan, Sunidhi Chauhan, Atif Aslam, SPB, K.S. Chithra, Ilaiyaraaja, Devi Sri Prasad, Thaman S, Pawan Singh, Khesari Lal Yadav, Shilpi Raj, etc.
- **Strict Western/Global Pop Exclusion**:
  - Explicit filter excludes foreign pop artists (Taylor Swift, Drake, BTS, Blackpink, Billie Eilish, Ariana Grande, Justin Bieber, Ed Sheeran, The Weeknd, etc.) from the Home feed.
- **Regional Fallback**:
  - If remote InnerTube browse yields sparse regional results, automated fallback queries top Indian charts via JioSaavn.

---

## 2. Anti-AI & Anti-Counterfeit Filtering

To maintain high audio and metadata quality, all search results and home feeds pass through `ContentQualityFilter`:

- **Anti-AI Detection**:
  - Drops tracks tagged with AI synthesis keywords (`ai cover`, `ai generated`, `suno`, `udio`, `rvc`, `so-vits`, `diff-svc`, `vocaloid ai`).
- **Anti-Counterfeit Protection**:
  - Blocks impersonations and spoofed titles mimicking unreleased or copyrighted films.
- **Anti-UGC & Junk Filtering**:
  - Rejects low-quality User-Generated Content (`UGC`), 1-hour loops, audio jukeboxes, karaoke tracks, reaction videos, status videos, and amateur bootlegs unless explicitly queried.

---

## 3. Recommendation Heuristics

`HomeRecommendationEngine` scores candidates using:
1. **Recency Decay**: Playback history weights decay exponentially with a 7-day half-life (168 hours).
2. **Completion Bonus**: Tracks completed or listened to beyond 80% receive a +2.0 boost.
3. **Fast Skip Penalty**: Tracks skipped within the first few seconds incur a -3.0 penalty.
4. **Time-of-Day Partitioning**: Boosts tracks played during matching time partitions (Morning 05:00-11:59, Afternoon 12:00-17:59, Night 18:00-04:59).
5. **Cold-Start Backfill**: For fresh installs, populates 21 Quick Picks from trending regional tracks.
