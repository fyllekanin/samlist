# Keep Room entities, Markdown parser models & kotlinx.serialization DTOs
-keep class app.samlist.data.model.** { *; }
-keep class app.samlist.data.local.** { *; }
-keep class app.samlist.data.sync.** { *; }
-keep class app.samlist.data.remote.** { *; }
-keep class app.samlist.data.update.** { *; }

# The photo text reader (ML Kit) finds its own parts by name and makes them with their empty constructor. Its own rules keep
# the classes but, since Android Gradle plugin 9, not the constructors: without this every photo "can't be read" in release builds
-keep class * implements com.google.firebase.components.ComponentRegistrar { <init>(); }
