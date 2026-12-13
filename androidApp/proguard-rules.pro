# cwMusic Player release shrinking rules (spec 9.14).
#
# The app itself uses no reflection-based serialization (Navidrome
# JSON is parsed manually with org.json, settings are plain
# SharedPreferences), so no app-class keep rules are needed.
# Media3, Coil, Compose and Ktor ship consumer rules that AGP
# applies automatically.
#
# Keep line numbers so release crash reports stay readable; the
# mapping file from the release build must be kept with each
# distributed version to de-obfuscate them.
-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile
