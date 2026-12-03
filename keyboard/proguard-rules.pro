# 맞춤키보드 R8 규칙
# 화면·서비스는 AndroidManifest 로 자동 보존됨. 라이브러리가 참조만 하는 주석 클래스 경고는 무시.
-dontwarn com.google.errorprone.annotations.**
-dontwarn javax.annotation.**
-dontwarn org.checkerframework.**
-dontwarn com.google.j2objc.annotations.**
-dontwarn org.jetbrains.annotations.**

# 로그 줄이기 (디버그 로그는 배포판에서 제거)
-assumenosideeffects class android.util.Log {
    public static int d(...);
    public static int v(...);
}
