================================================================================
Just Enough Guns (JEG) — Windows Mod + Optional VB-CABLE Companion Bundle
================================================================================

WHAT IS IN THIS ARCHIVE
-----------------------
1. mods/@JAR_NAME@
   -> The actual Minecraft Fabric mod JAR (JEG @VERSION@).
   -> Copy ONLY this JAR into your Minecraft Fabric "mods" folder.
   -> JEG works on Windows, macOS, and Linux without VB-CABLE.

2. optional-vb-cable/  (OPTIONAL — Windows only, for Spotify vehicle radio)
   -> Contains the authentic, unmodified official VB-Audio VB-CABLE archive
      (VBCABLE_Driver_Pack46.zip), its SHA-256 checksum, and an optional
      user-initiated setup launcher (Install-VB-CABLE-Optional.cmd).
   -> Only needed if you want to stream Spotify into JEG's 3D vehicle radio
      without hearing double audio (echo). You do NOT need this for normal
      gameplay, YouTube/URL radio, or normal Spotify listening outside JEG.

NOTE ABOUT "DCSB VIRTUAL AUDIO CABLE"
-------------------------------------
DCSB (Death Counter and Soundboard) is a soundboard application, not a virtual
audio driver. Its setup guides use VB-Audio VB-CABLE (CABLE Input / CABLE
Output), which is the standard free virtual audio cable supported by JEG.

OPTIONAL FIRST-RUN SETUP (WINDOWS)
----------------------------------
1. Extract this entire ZIP to a normal folder (for example, your Desktop or
   Downloads folder). Do not run the setup directly from inside a ZIP preview.
2. Install the mod: copy "mods/@JAR_NAME@" into your Fabric "mods" folder.
3. (Optional — only for Spotify 3D vehicle radio):
   a. Open the "optional-vb-cable" folder and double-click:
      Install-VB-CABLE-Optional.cmd
   b. The launcher checks whether VB-CABLE is already installed, verifies the
      SHA-256 checksum of VBCABLE_Driver_Pack46.zip and the VB-Audio publisher
      signature on the installer, and asks for your confirmation.
   c. Type Y and press Enter to launch the official VB-Audio installer.
      Windows will show a User Account Control (UAC) Administrator prompt.
   d. In the VB-Audio window, click "Install Driver", wait for completion,
      and REBOOT Windows so the audio driver initializes cleanly.
4. Keep your normal audio untouched & use Spotify 3D vehicle radio:
   - After rebooting, open Windows Sound settings and make sure your normal
     speakers or headphones (NOT "CABLE Input") are still set as your default
     Output device.
   - Normal Spotify and all other apps continue playing through your normal
     speakers/headphones — JEG does NOT modify Windows audio routing settings
     and does NOT auto-pause Spotify.
   - In Minecraft, click the Spotify button in a vehicle's radio screen:
     * Immediately streams to other players in No-echo mode (you keep hearing
       Spotify normally on your desktop).
     * To ALSO hear Spotify as local 3D in-game vehicle audio without echo,
       open Windows Settings -> System -> Sound -> Volume mixer and set
       Spotify's Output device to "CABLE Input (VB-Audio Virtual Cable)".
       JEG detects the isolated live Spotify session within ~2 seconds and
       enables local 3D radio; switch Spotify back to Default in Volume mixer
       anytime to return to normal desktop playback (JEG drops back to No-echo).
     * Note: Windows only moves an app's live audio session when that app
       reopens its audio stream. If audio stays on the previous device after
       selecting "CABLE Input" or switching back to "Default", pause/resume
       or restart Spotify so it opens a fresh stream on the new device.

HOW TO UNDO / UNINSTALL VB-CABLE
--------------------------------
1. Re-run "optional-vb-cable\Install-VB-CABLE-Optional.cmd" (or extract
   VBCABLE_Driver_Pack46.zip and run VBCABLE_Setup_x64.exe as Administrator).
2. Confirm to open the native VB-Audio installer, then click "Remove Driver".
3. Reboot Windows. Your normal audio devices remain unchanged.

THIRD-PARTY ATTRIBUTION & LICENSING (VB-AUDIO VB-CABLE)
-------------------------------------------------------
- Origin: www.vb-cable.com (VB-Audio Software — Vincent Burel)
- VB-CABLE is a donationware, all participations are welcome.
  If you find VB-CABLE useful, you can support its author at:
  https://vb-audio.com/Cable/
- Licensing terms: https://vb-audio.com/Services/licensing.htm
- This bundle includes ONLY the regular free VB-CABLE package AS IS and
  unmodified. Paid VB-Audio packages (VB-CABLE A+B, C+D) are not included.
- For professional, commercial, corporate, or institutional deployments where
  end users cannot independently donate, you must purchase appropriate licenses
  from the VB-Audio WebShop per https://vb-audio.com/Services/licensing.htm.
