package top.niunaijun.blackbox.core.system;

import android.content.pm.ApplicationInfo;
import android.os.Binder;
import android.os.ConditionVariable;
import android.os.IInterface;
import android.os.Process;

import java.util.Arrays;

import top.niunaijun.blackbox.core.IBActivityThread;
import top.niunaijun.blackbox.entity.AppConfig;
import top.niunaijun.blackbox.proxy.ProxyManifest;

public class ProcessRecord extends Binder {
    public final ApplicationInfo info;
    final public String processName;
    public final String processInstanceName;
    final public String processKey;
    public IBActivityThread bActivityThread;
    public IInterface appThread;
    public int uid;
    public int pid;
    public int buid;
    public int bpid;
    public int callingBUid;
    public int userId;

    public ConditionVariable initLock = new ConditionVariable();

    public ProcessRecord(ApplicationInfo info, String processName) {
        this(info, processName, null);
    }

    public ProcessRecord(ApplicationInfo info, String processName, String processInstanceName) {
        this.info = info;
        this.processName = processName;
        this.processInstanceName = processInstanceName;
        this.processKey = processInstanceName == null || processInstanceName.isEmpty()
                ? processName : processName + "#isolated:" + processInstanceName;
    }

    public int getCallingBUid() {
        return callingBUid;
    }

    @Override
    public int hashCode() {
        return Arrays.hashCode(new Object[]{processName, pid, buid, bpid, uid, pid, userId});
    }

    public String getProviderAuthority() {
        return ProxyManifest.getProxyAuthorities(bpid);
    }

    public AppConfig getClientConfig() {
        AppConfig config = new AppConfig();
        config.packageName = info.packageName;
        config.processName = processName;
        config.processInstanceName = processInstanceName;
        config.bpid = bpid;
        config.buid = buid;
        config.uid = uid;
        config.callingBUid = callingBUid;
        config.userId = userId;
        config.token = this;
        top.niunaijun.blackbox.core.network.CloneProxyConfig proxy =
                top.niunaijun.blackbox.core.network.CloneProxyStore.read(
                        top.niunaijun.blackbox.BlackBoxCore.getContext(), info.packageName, userId);
        config.proxyType = proxy.type;
        config.proxyUdpRelayEnabled = proxy.socksUdpRelayEnabled;
        config.proxyPort = proxy.port;
        config.proxyHost = proxy.resolvedHost.isEmpty() ? proxy.host : proxy.resolvedHost;
        config.proxyUser = proxy.username;
        config.proxyPassword = proxy.password;
        return config;
    }

    public void kill() {
        if (pid > 0) {
            try {
                Process.killProcess(pid);
            } catch (Throwable e) {
                e.printStackTrace();
            }
        }
    }

    public String getPackageName() {
        return info.packageName;
    }
}
