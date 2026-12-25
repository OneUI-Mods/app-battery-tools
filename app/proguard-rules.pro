# ==============================================================================
# AppBatteryTools R8 最適化ルール
# ==============================================================================

# 積極的なインライン化・アクセス最適化・内部パッケージ集約を有効化
-optimizationpasses 5
-allowaccessmodification
-repackageclasses 'o'

# Vector (libxposed API 102) のエントリーポイントとライフサイクルメソッドを保持
-keep class net.ryuya_dev.appbatterytools.HookEntry {
    public <init>();
    public void onModuleLoaded(io.github.libxposed.api.XposedModuleInterface$ModuleLoadedParam);
    public void onPackageReady(io.github.libxposed.api.XposedModuleInterface$PackageReadyParam);
    public boolean onHotReloading(io.github.libxposed.api.XposedModuleInterface$HotReloadingParam);
    public void onHotReloaded(io.github.libxposed.api.XposedModuleInterface$HotReloadedParam);
}

# AndroidManifest 登録コンポーネント
-keep class net.ryuya_dev.appbatterytools.ModuleApplication { public <init>(); }
-keep class net.ryuya_dev.appbatterytools.MainActivity { public <init>(); }
-keep class net.ryuya_dev.appbatterytools.LicensesActivity { public <init>(); }
-keep class net.ryuya_dev.appbatterytools.ModuleProvider { public <init>(); }
-keep class net.ryuya_dev.appbatterytools.BootReceiver { public <init>(); }
-keep class net.ryuya_dev.appbatterytools.ConfigurationAccessReceiver { public <init>(); }
-keep class io.github.libxposed.service.XposedProvider { public <init>(); }

# 自アプリ C JNI (Java_net_ryuya_1dev_appbatterytools_NativeHeapPurge_nativePurge) を保持
-keep class net.ryuya_dev.appbatterytools.NativeHeapPurge {
    native <methods>;
}

# libxposed service の Binder / AIDL / Parcelable 境界を保持
-keep class io.github.libxposed.service.XposedServiceHelper {
    static void onBinderReceived(android.os.IBinder);
}
-keep interface io.github.libxposed.service.I* { *; }
-keep class io.github.libxposed.service.I*$* { *; }
-keep class io.github.libxposed.service.* implements android.os.Parcelable {
    public static final ** CREATOR;
}

# compileOnly 依存に対する警告抑止
-dontwarn io.github.libxposed.**
-dontwarn org.luckypray.dexkit.**
