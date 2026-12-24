#!/usr/bin/env python3
"""Idempotent V8 Gradle repair; runs AFTER tools/apply_v8.py.
Adds biometric dependency and BuildConfig values without replacing other app dependencies.
"""
from pathlib import Path
import re
p=Path('forthing-app/build.gradle.kts')
if not p.is_file(): raise SystemExit('Missing forthing-app/build.gradle.kts')
s=p.read_text(encoding='utf-8')
# Version is always V8
s,n=re.subn(r'\bversionCode\s*=\s*\d+', 'versionCode = 80', s, count=1)
if n!=1: raise SystemExit('versionCode not found')
s,n=re.subn(r'\bversionName\s*=\s*"[^"]*"', 'versionName = "8.0.0"', s, count=1)
if n!=1: raise SystemExit('versionName not found')
# V8 requires BuildConfig generation
if re.search(r'buildConfig\s*=\s*false',s):
    s=re.sub(r'buildConfig\s*=\s*false','buildConfig = true',s)
if not re.search(r'buildConfig\s*=\s*true',s):
    android=re.search(r'\bandroid\s*\{',s)
    if not android: raise SystemExit('android block not found')
    s=s[:android.end()]+'\n    buildFeatures { buildConfig = true }\n'+s[android.end():]
# The public Supabase client key is safe to include in the APK; never supply a service-role key.
# Insert values within defaultConfig, even if previous V8 patcher did not run correctly.
start=re.search(r'\bdefaultConfig\s*\{',s)
if not start: raise SystemExit('defaultConfig block not found')
pos=start.end(); depth=1; i=pos
while i<len(s) and depth:
    if s[i]=='{': depth+=1
    elif s[i]=='}': depth-=1
    i+=1
if depth: raise SystemExit('defaultConfig braces invalid')
block=s[pos:i-1]
# Remove any previous definitions to avoid duplicates.
block=re.sub(r'^\s*buildConfigField\(\s*"String"\s*,\s*"SUPABASE_(?:URL|ANON_KEY)"[^\n]*\n','',block,flags=re.M)
# Existing V8 patch may define supaUrl/supaKey. Reuse those when present.
if not re.search(r'\bval\s+supaUrl\s*=',block):
    block+='\n        val supaUrl = (System.getenv("FORTHING_SUPABASE_URL") ?: "").trim().trimEnd(\'/\')\n'
if not re.search(r'\bval\s+supaKey\s*=',block):
    block+='        val supaKey = (System.getenv("FORTHING_SUPABASE_ANON_KEY") ?: "").trim()\n'
block+="""        buildConfigField("String", "SUPABASE_URL", "\\\"" + supaUrl + "\\\"")
        buildConfigField("String", "SUPABASE_ANON_KEY", "\\\"" + supaKey + "\\\"")
"""
s=s[:pos]+block+s[i-1:]
# Add AndroidX biometric library in the existing dependencies block
if 'androidx.biometric:biometric:' not in s:
    dep=re.search(r'\bdependencies\s*\{',s)
    if not dep: raise SystemExit('dependencies block not found')
    s=s[:dep.end()]+'\n    implementation("androidx.biometric:biometric:1.1.0")\n'+s[dep.end():]
p.write_text(s,encoding='utf-8')
assert s.count('"SUPABASE_URL"')==1 and s.count('"SUPABASE_ANON_KEY"')==1
print('V8 Gradle fixed: Biometric, BuildConfig Supabase fields, version 8.0.0')
