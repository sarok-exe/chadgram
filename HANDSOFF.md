# HANDOFF: Chadgram (FeurStagram port for 32-bit Android 9)

## Goal
Build **Chadgram** — a rebrand of FeurStagram — as a patched official Instagram app that installs and runs on the user's **Huawei JAT-L29, Android 9, 32-bit only (armeabi-v7a)**. Use the same Morphe patch framework and the same add-ons/features as FeurStagram, just renamed and ported to a compatible 32-bit Instagram. All Morphe tooling stays on this computer; only the finished **Chadgram APK** goes on the phone.

## Device (confirmed via adb)
- Device ID: `FTNNW20707004188`
- Model: `JAT-L29`
- Android: `9` / API `28`
- CPU ABI: `armeabi-v7a,armeabi` (32-bit only, `zygote32`)
- Storage: `/data` ~77% used (~13GB free)
- No Instagram / Instagram Lite / Chadgram currently installed.

## Why previous FeurStagram APKs failed
Old FeurStagram builds (`feurstagram-v410.apk`, `feurstagram-classic.apk`) are **64-bit only** (`lib/arm64-v8a`) → `INSTALL_FAILED_NO_MATCHING_ABIS`. This is not an Android 9/minSdk issue. Fix is to patch a **32-bit (armeabi-v7a)** Instagram base.

## Repo / Environment
- Chadgram project: `/home/sarok/projects/chadgram/` (rebranded from FeurStagram reference)
- FeurStagram reference: `/home/sarok/projects/feurstagram-reference/`
- Morphe CLI: `/home/sarok/projects/chadgram/tools/morphe-desktop-1.19.0-dev.19-all.jar`
- Local maven repo: `/home/sarok/projects/chadgram/tools/localmaven/`
- Decompile/reference: `/home/sarok/projects/re-work/ig451/`
- Build output dir: `/home/sarok/projects/re-work/ig451/` (avoid filling tmpfs)

## Questions & Answers
1. **Ever installed before?** Never installed on the phone (likely).
2. **Base to test first?** Download a 32-bit `armeabi-v7a` **Instagram 451** from APKPure to test install/launch with adb.
3. **Install mode?** **Side-by-side / clone**. Install as separate app, don't replace existing Instagram.
4. **Priority?** Test **install + launch + settings menu + Reels blocking first**. Everything else after.
5. **Login?** Must work with a **real Instagram account** (like FeurStagram). Login handled on phone by user; I won't ask for credentials.
6. **APK source?** APKPure is fine.
7. **Morphe meaning?** Yes — use the **same Morphe patch framework and same add-ons/features** as FeurStagram, renamed to Chadgram. Morphe stays on this PC. Only finished Chadgram APK goes on phone.

## Additional Clarifications
- **Package/name:** `com.instagram.android.chadgram` with app label **Chadgram**.
- **Update checker:** **Disabled** (new brand app).
- **Fallback:** If login is refused on 451, automatically fall back to a 32-bit **Instagram 452** base and rebuild.
- **Morphe on phone:** No. Morphe is the compiler/framework used on PC. Only the finished Chadgram APK goes on the phone.

## Plan (to execute on "start")
1. **Get base** - Download a 32-bit `armeabi-v7a` Instagram 451 APK from APKPure to `/home/sarok/projects/re-work/ig451/` (or working dir).
2. **Prepare Chadgram build** - Use `/home/sarok/projects/chadgram/` with same Morphe patch framework and add-ons, rebrand to Chadgram, disable update checker. Fix build environment if needed to produce a real patch bundle.
3. **Patch** - Patch base with clone mode (`--clone`) to produce side-by-side APK as `com.instagram.android.chadgram` labeled `Chadgram`.
4. **Install & test** - Install via `adb -s FTNNW20707004188 install -r` (or fresh), launch, verify settings menu and **Reels blocking**.
5. **Fallback** - If login refused on 451, switch to 32-bit 452 base and rebuild.
6. **Iterate** - If core works, port/verify rest (home feed, explore, ads, telemetry).

## Rules
- Nothing changed yet. Wait for "start".
- Don't install Morphe on phone. Only Morphe tools on PC.
- Don't touch existing packages unnecessarily.
- Keep responses minimal as requested.
