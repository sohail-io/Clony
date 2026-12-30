package black.android.app;

import top.niunaijun.blackreflection.annotation.BClassName;
import top.niunaijun.blackreflection.annotation.BField;

@BClassName("android.app.StatsManager")
public interface StatsManager {
    @BField
    Object mStatsManagerService();
}
