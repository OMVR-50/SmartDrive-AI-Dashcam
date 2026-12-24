# Forthing Dash-Cam 8.0.0 – Developer Edition setup

## A. Upload to GitHub (keep the folder paths)
New:      forthing-app/src/main/java/com/forthing/dashcam/Remote.kt
New:      forthing-app/src/main/java/com/forthing/dashcam/DevCenter.kt
Replace:  forthing-app/src/main/java/com/forthing/dashcam/Ui.kt
New:      tools/apply_v8.py
Replace:  .github/workflows/android.yml
Keep everything from V7.1 (MainActivity.kt, Radar.kt, Widgets.kt, Icons.kt, build.gradle.kts, logo ...).
tools/apply_v8.py upgrades the V7.1 code to 8.0.0 during every build.

## B. Create your free Forthing cloud (Supabase) – one time, ~10 minutes
1. supabase.com -> New project (region: closest to Egypt, e.g. Frankfurt).
2. SQL Editor -> paste backend/forthing_cloud.sql -> Run.
3. Authentication -> Users -> Add user -> your e-mail + a strong password -> tick "Auto confirm".
4. SQL Editor -> run (with your e-mail):
   insert into public.admins (user_id, email) select id, email from auth.users where email = 'YOUR-EMAIL';
5. Authentication -> Sign In / Providers -> Email: turn OFF "Allow new users to sign up"
   (so nobody else can create an account). Turn ON MFA if you like.
6. Project Settings -> API -> copy "Project URL" and the "anon public" key.

## C. Give the keys to GitHub (never paste them in code)
Repository -> Settings -> Secrets and variables -> Actions -> New repository secret:
  FORTHING_SUPABASE_URL       = Project URL
  FORTHING_SUPABASE_ANON_KEY  = anon public key
Then Actions -> run the workflow.

## D. Open the Developer Center
Settings -> tap the Forthing logo 7 times -> fingerprint -> your e-mail + password.
Your phone needs a fingerprint registered in Android settings.

## Security notes
- The anon key is public by design; every table is protected by Row Level Security.
  Only accounts listed in public.admins can publish, change licences or read devices/logs.
- The admin password is never stored in the app; the session lives only in memory and locks
  after 5 minutes, when the app goes to background, or when you leave the screen.
- 5 wrong attempts lock the login for 5 minutes on that phone (Supabase also rate-limits).
- Never use the service_role key in the app or in GitHub secrets for this app.
