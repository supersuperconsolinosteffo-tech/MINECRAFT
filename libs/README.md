# Compile-time libraries

These jars are **only** needed to compile the plugin offline; they are never shaded into
`dist/MaceRoulette-1.0.0.jar` and are not installed on the server.

| Jar | Purpose | Origin / license |
|---|---|---|
| `paper-api.jar` | Paper 1.21.4 Bukkit/Paper API | PaperMC, GPL-3.0 |
| `adventure-api.jar`, `adventure-key.jar`, `examination-api.jar` | Adventure text/title/boss-bar API used by Paper | KyoriPowered, MIT |
| `bungeecord-chat.jar` | referenced by `Player`/`CommandSender` signatures in the API; compile-time only | SpigotMC, BSD-3 |
| `guava.jar` | referenced by the Paper API | Google, Apache-2.0 |
| `annotations.jar` | `@NotNull`/`@Nullable` annotations used by the API | JetBrains, Apache-2.0 |
| `ecj.jar` | Eclipse compiler used by `build.sh` (Java 21 source/target) | Eclipse Foundation, EPL-2.0 |

`build.sh` puts every jar except `ecj.jar` on the compile classpath. On a normal machine the same
build can be done with `mvn package` (see `pom.xml`), which downloads these from Maven Central /
repo.papermc.io instead of using this folder.

The plugin itself only uses `org.bukkit.*` and `net.kyori.adventure.*` classes; a runtime Paper
server supplies all of them.
