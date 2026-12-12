# Persisted WorkSpecs refer to this class by name across app updates.
-keep class dev.ai.elements.scheduler.DispatchWorker {
    public <init>(android.content.Context, androidx.work.WorkerParameters);
}
