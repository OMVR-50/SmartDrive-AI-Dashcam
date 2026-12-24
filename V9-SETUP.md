# Forthing Dash-Cam V9.0.0 – setup

## 1. Supabase (fixes licence 404 and radar HTTP 404)
1. Supabase → SQL Editor → New query → paste ALL of `backend/forthing_cloud_v9.sql` → Run.
2. Authentication → Users → Add user (your e-mail + password, auto-confirm).
3. Run the last line of the SQL file once with your e-mail (makes you administrator).
4. In the app: Settings → Forthing cloud → Test cloud connection. All lines must show ✓.

## 2. GitHub
1. Delete the old repository content (or the folders `forthing-app`, `tools`, `backend`, `.github`) and the stray root files such as `MainActivity (12).kt`, `AndroidManifest (11).xml`.
2. Upload everything from this ZIP, keeping the folders exactly as they are.
3. Secrets (Settings → Secrets and variables → Actions): `FORTHING_SUPABASE_URL`, `FORTHING_SUPABASE_ANON_KEY` (publishable/anon key only – never the service-role key).
4. Actions → Forthing Dash-Cam V9 → Run workflow. Download the artifact `Forthing-Dash-Cam-V9.0.0-apk`.

## Notes
- Search uses OpenStreetMap Nominatim; routes use OSRM (routing.openstreetmap.de). Both are free fair-use services.
- Turn-by-turn voice navigation opens in Google Maps (Navigate button); the in-app map shows the route line, distance, time and step list.
- Factory DVR live view and SD-card functions must be tested on the car's DVR Wi-Fi.
