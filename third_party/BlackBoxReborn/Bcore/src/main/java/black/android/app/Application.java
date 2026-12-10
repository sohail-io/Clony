package black.android.app;

import android.content.Context;

import top.niunaijun.blackreflection.annotation.BClassName;
import top.niunaijun.blackreflection.annotation.BMethod;

@BClassName("android.app.Application")
public interface Application {
    @BMethod
    void attach(Context context);
}
