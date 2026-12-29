# The speech library looks up these classes and their fields by name.
-keep class com.k2fsa.sherpa.onnx.** { *; }
# ML Kit creates these from their names in the manifest, and its own rules do not keep the constructors.
-keep class * implements com.google.firebase.components.ComponentRegistrar { <init>(); }
# Credential Manager finds Google Play services by name.
-if class androidx.credentials.CredentialManager
-keep class androidx.credentials.playservices.** { *; }
