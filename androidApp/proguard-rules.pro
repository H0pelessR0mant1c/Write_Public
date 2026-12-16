# Bouncy Castle: Write uses only Argon2 and HKDF; the rest of the library references JDK classes Android lacks.
-dontwarn org.bouncycastle.**
-keep class org.bouncycastle.crypto.generators.Argon2BytesGenerator { *; }
-keep class org.bouncycastle.crypto.generators.HKDFBytesGenerator { *; }
# kotlinx.serialization keeps its generated serializers through its own consumer rules.
# No logging calls ship in release builds.
-assumenosideeffects class android.util.Log { *; }
# Post-quantum key exchange for device sync (ML-KEM) and X25519 are referenced directly; keep them whole anyway.
-keep class org.bouncycastle.crypto.**.MLKEM* { *; }
-keep class org.bouncycastle.math.ec.rfc7748.** { *; }
# ONNX Runtime (on-device OCR) is called from native code.
-keep class ai.onnxruntime.** { *; }
-dontwarn ai.onnxruntime.**
# ZXing (QR pairing codes)
-dontwarn com.google.zxing.**
