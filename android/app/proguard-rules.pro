# SQLCipher's Java side is called from its native library by name.
-keep class net.zetetic.database.** { *; }
# Glance creates widget action callbacks from their class names.
-keep class * implements androidx.glance.appwidget.action.ActionCallback { <init>(); }
# WorkManager (widgets, background import) creates these from their class names.
-keep class * extends androidx.work.InputMerger { <init>(); }
-keep class * extends androidx.work.ListenableWorker { <init>(android.content.Context, androidx.work.WorkerParameters); }
