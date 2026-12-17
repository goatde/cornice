# ML Kit crea questi registrar per riflessione, partendo dai nomi nel manifest.
# Senza la regola R8 ne toglie il costruttore e FaceDetection.getClient() va in crash.
-keep class * implements com.google.firebase.components.ComponentRegistrar { <init>(); }
