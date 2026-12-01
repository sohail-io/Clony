package black.android.content.pm;

import android.os.IBinder;
import android.os.IInterface;

import top.niunaijun.blackreflection.annotation.BClassName;
import top.niunaijun.blackreflection.annotation.BStaticMethod;

@BClassName("android.content.pm.ICrossProfileApps$Stub")
public interface ICrossProfileAppsStub {
    @BStaticMethod
    IInterface asInterface(IBinder binder);
}
