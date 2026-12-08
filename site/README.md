# SignalMap site

The dashboard as a tabbed React app: Overview, Map, Diagnosis, 3D, Live, Walks, Validation, How it works.

- **Use it:** start the laptop server (`backend/`, port 8000) and open `http://<laptop>:8000/web/site/`.
  The built files are in `web/site/`, so no Node is needed on the demo laptop.
- **Work on it:** `npm install`, then `npm run dev` (http://localhost:5173, API calls go to :8000), and `npm run build` to refresh `web/site/`.

Data: the demo walk comes from `contracts/fixtures/`; real walks from the server API in `web/SERVER_API.md`.
Thresholds come only from `contracts/profiles_v1.json`. The 3D view reuses `web/terrain.js`; the example house is `web/house.html`.
