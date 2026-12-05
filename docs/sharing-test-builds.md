# Sharing a test build with friends

A test build is one file, `partybase-<version>-all.jar`, with RuneLite and Partybase inside. Friends run it with a
small script; they don't need Git, Gradle or an editor. Everyone testing together should run the same build.

## Your side: make and share a build

**Quick way:** one script does steps 1 to 3 (version, build with tests, zip on your Desktop):

```powershell
cd C:\Users\Matthew\repos\partybase
powershell -ExecutionPolicy Bypass -File .\tools\make-test-build.ps1 -Version 0.1.1
```

Leave out `-Version` to build the version already in `build.gradle`, and add `-OutDir <folder>` to put the zip
somewhere other than the Desktop. It stops without a zip if a test fails. Then go on with step 4. The steps below do
the same by hand.

1. **Pick a version** so everyone can tell builds apart. In `build.gradle`, raise `version` (for example
   `0.1.0` to `0.1.1`). The jar's name follows it.

2. **Build it** in PowerShell:

   ```powershell
   cd C:\Users\Matthew\repos\partybase
   $env:JAVA_HOME = "C:\Program Files\Eclipse Adoptium\jdk-11.0.19.7-hotspot"
   .\gradlew.bat build shadowJar
   ```

   `build` runs the tests first. The jar lands in `build\libs\partybase-<version>-all.jar` (about 44 MB).

3. **Put the jar and the launcher in one zip:**

   ```powershell
   $v = "0.1.1"   # the version you set
   $out = "$HOME\Desktop\partybase-$v"
   New-Item -ItemType Directory -Force $out | Out-Null
   Copy-Item "build\libs\partybase-$v-all.jar", "tools\start-partybase.ps1" $out
   Compress-Archive -Path "$out\*" -DestinationPath "$HOME\Desktop\partybase-$v.zip" -Force
   ```

4. **Share the zip.** It's too big for a normal Discord upload (10 MB), so use one of these:
   - **GitHub release** (friends need access to the private repo; add them under the repo's Settings >
     Collaborators). Install the GitHub CLI once with `winget install GitHub.cli`, sign in with
     `gh auth login` as MatthewLoller, then:

     ```powershell
     gh release create "v$v" "$HOME\Desktop\partybase-$v.zip" --repo MatthewLoller/partybase --prerelease --title "Partybase $v test" --notes "Test build"
     ```

     They download it from the repo's Releases page.
   - **Google Drive or OneDrive:** upload the zip and send the link.

5. **Send each friend their server key** for the party server, separately from the zip. Make one in WSL:

   ```
   cd ~/repos/partybase-server
   AWS_PROFILE=personal npm run keys -- create <friend>
   ```

## Your friends' side: run it

1. **Install Java 11** once, in PowerShell:

   ```powershell
   winget install EclipseAdoptium.Temurin.11.JDK
   ```

2. **Unzip** the zip anywhere, for example to `Downloads\partybase-0.1.1`.

3. **Start it:** right-click `start-partybase.ps1` and choose **Run with PowerShell**. If Windows says scripts are
   disabled, run this instead, in PowerShell from that folder:

   ```powershell
   powershell -ExecutionPolicy Bypass -File .\start-partybase.ps1
   ```

   RuneLite opens after about 20 seconds with Partybase in the sidebar (the hippo icon). Keep the PowerShell window
   open while playing; closing it closes RuneLite.

4. **Log in:** in the sidebar, click the **Jagex account** button, then **Add Jagex Account**, sign in in the window
   that opens, pick a character and press **Play Now**. Next time, just pick the character.

5. **Use the party server:** open RuneLite's settings (wrench icon), search **Partybase**, open **Party server** and
   fill in:
   - **Server URL:** `wss://7wxxfv85h4.execute-api.us-west-1.amazonaws.com/prod`
   - **Server key:** the key you were sent.

6. **Join the party** in Partybase's Party info tab with the passphrase you were given.

### Good to know

- **Your settings:** the test build uses your normal RuneLite settings, so your other plugins load in it too. If
  Partybase warns that a plugin like GoldenDPS or Visual Metronome is also on, turn that one off while testing.
- **Updating:** download the new zip, unzip it to a new folder, and run its `start-partybase.ps1`. Delete the old
  folder.
- **Only run builds from someone you trust:** a build is a whole RuneLite client.
