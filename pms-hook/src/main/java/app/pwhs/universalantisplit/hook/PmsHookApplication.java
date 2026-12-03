package app.pwhs.universalantisplit.hook;

import android.app.Application;
import android.content.Context;

public class PmsHookApplication extends Application {
    @Override
    protected void attachBaseContext(Context base) {
        super.attachBaseContext(base);
        PmsHookCore.install(base);
    }
}
