SpotCraft - /music mod for Minecraft Java 1.21.11 (Fabric, client side)

BUILD (needs internet, do once)
  A) Install Java 25 JDK, then double-click build.bat
  B) Or upload this folder to a new GitHub repo -> Actions tab -> download "spotcraft-mod"
     (make sure the .github folder gets uploaded)
INSTALL
  Install Fabric Loader for 1.21.11, put Fabric API and spotcraft-1.0.0.jar in .minecraft/mods

USE
  /music <song name>   searches Audius (free, no account, no Premium) and plays it.
  Your own mp3/wav files in .minecraft/config/spotcraft/music are checked first.

COMMANDS
  /music pause | resume | stop | next | back
  /music forward 30 | backward 10 | volume 50 | now
  /music queue <song> | like | save <playlist> | playlist <name>
  /music list | url <direct mp3 link>
