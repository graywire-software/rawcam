# RawCam ProGuard / R8 Rules
# Keep Android View classes referenced from XML layouts if needed
-keepclassmembers class * extends android.view.View {
    public <init>(android.content.Context, android.util.AttributeSet);
}
