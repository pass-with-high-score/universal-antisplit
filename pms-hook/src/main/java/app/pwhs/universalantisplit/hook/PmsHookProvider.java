package app.pwhs.universalantisplit.hook;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.content.Context;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.Signature;
import android.content.pm.SigningInfo;
import android.database.Cursor;
import android.net.Uri;
import android.os.Build;

import java.io.DataInputStream;
import java.io.InputStream;
import java.lang.reflect.Field;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;

public class PmsHookProvider extends ContentProvider implements InvocationHandler {
    private static final int GET_SIGNATURES = 64;
    private static final int GET_SIGNING_CERTIFICATES = 134217728;

    private String appPkgName = "";
    private Object basePms = null;
    private byte[][] originalSignatures = null;

    @Override
    public boolean onCreate() {
        Context context = getContext();
        if (context != null) {
            bypassHiddenApi();
            installHook(context);
        }
        return true;
    }

    private static void bypassHiddenApi() {
        if (Build.VERSION.SDK_INT < 28) {
            return;
        }
        try {
            Method forName = Class.class.getDeclaredMethod("forName", String.class);
            Method getDeclaredMethod = Class.class.getDeclaredMethod(
                    "getDeclaredMethod", String.class, Class[].class);
            Class<?> vmRuntimeClass = (Class<?>) forName.invoke(null, "dalvik.system.VMRuntime");
            Method getRuntime = (Method) getDeclaredMethod.invoke(vmRuntimeClass, "getRuntime", null);
            Method setHiddenApiExemptions = (Method) getDeclaredMethod.invoke(
                    vmRuntimeClass, "setHiddenApiExemptions", new Class<?>[]{String[].class});
            Object vmRuntime = getRuntime.invoke(null);
            setHiddenApiExemptions.invoke(vmRuntime, (Object) new String[]{"L"});
        } catch (Throwable ignored) {
        }
    }

    private void installHook(Context context) {
        try {
            this.appPkgName = context.getPackageName();
            this.originalSignatures = loadSignatures(context);
            if (this.originalSignatures == null || this.originalSignatures.length == 0) {
                return;
            }
            Class<?> activityThreadClass = Class.forName("android.app.ActivityThread");
            Method currentActivityThread = activityThreadClass.getDeclaredMethod("currentActivityThread");
            currentActivityThread.setAccessible(true);
            Object activityThread = currentActivityThread.invoke(null);
            Field sPackageManagerField = activityThreadClass.getDeclaredField("sPackageManager");
            sPackageManagerField.setAccessible(true);
            this.basePms = sPackageManagerField.get(activityThread);
            Class<?> iPackageManagerClass = Class.forName("android.content.pm.IPackageManager");
            Object proxy = Proxy.newProxyInstance(
                    iPackageManagerClass.getClassLoader(),
                    new Class<?>[]{iPackageManagerClass},
                    this
            );
            sPackageManagerField.set(activityThread, proxy);
            PackageManager pm = context.getPackageManager();
            Field mPmField = pm.getClass().getDeclaredField("mPM");
            mPmField.setAccessible(true);
            mPmField.set(pm, proxy);
        } catch (Throwable ignored) {
        }
    }

    private byte[][] loadSignatures(Context context) {
        try {
            InputStream inputStream = context.getAssets().open("antisplit_signatures.bin");
            DataInputStream dataInput = new DataInputStream(inputStream);
            int count = dataInput.read() & 0xFF;
            byte[][] signatures = new byte[count][];
            for (int i = 0; i < count; i++) {
                int len = dataInput.readInt();
                byte[] cert = new byte[len];
                dataInput.readFully(cert);
                signatures[i] = cert;
            }
            dataInput.close();
            inputStream.close();
            return signatures;
        } catch (Throwable ignored) {
            return null;
        }
    }

    @Override
    @SuppressWarnings("deprecation")
    public Object invoke(Object proxy, Method method, Object[] args) throws Throwable {
        String name = method.getName();
        if (("getPackageInfo".equals(name) || "getPackageInfoAsUser".equals(name))
                && args != null && args.length >= 2) {
            if (appPkgName.equals(args[0])
                    && originalSignatures != null && originalSignatures.length > 0) {
                long flags;
                if (args[1] instanceof Integer) {
                    flags = ((Integer) args[1]).longValue();
                } else if (args[1] instanceof Long) {
                    flags = (Long) args[1];
                } else {
                    flags = 0L;
                }
                boolean wantSignatures = (flags & GET_SIGNATURES) != 0;
                boolean wantSigningCerts = (flags & GET_SIGNING_CERTIFICATES) != 0;
                if (wantSignatures || wantSigningCerts) {
                    PackageInfo info = (PackageInfo) method.invoke(basePms, args);
                    if (info != null) {
                        if (wantSignatures) {
                            Signature[] sigs = new Signature[originalSignatures.length];
                            for (int i = 0; i < originalSignatures.length; i++) {
                                sigs[i] = new Signature(originalSignatures[i]);
                            }
                            info.signatures = sigs;
                        }
                        if (wantSigningCerts && Build.VERSION.SDK_INT >= 28) {
                            patchSigningInfo(info, originalSignatures);
                        }
                    }
                    return info;
                }
            }
        }
        return method.invoke(basePms, args);
    }

    private void patchSigningInfo(PackageInfo info, byte[][] signatures) {
        try {
            Signature[] sigs = new Signature[signatures.length];
            for (int i = 0; i < signatures.length; i++) {
                sigs[i] = new Signature(signatures[i]);
            }
            if (info.signingInfo != null) {
                Field signingDetailsField = SigningInfo.class.getDeclaredField("mSigningDetails");
                signingDetailsField.setAccessible(true);
                Object signingDetails = signingDetailsField.get(info.signingInfo);
                if (signingDetails != null) {
                    Field signaturesField = signingDetails.getClass().getDeclaredField("signatures");
                    signaturesField.setAccessible(true);
                    signaturesField.set(signingDetails, sigs);
                    try {
                        Field pastField = signingDetails.getClass().getDeclaredField("pastSigningCertificates");
                        pastField.setAccessible(true);
                        pastField.set(signingDetails, sigs);
                    } catch (Throwable ignored) {
                    }
                }
            }
        } catch (Throwable ignored) {
        }
    }

    @Override
    public Cursor query(Uri uri, String[] projection, String selection, String[] selectionArgs, String sortOrder) {
        return null;
    }

    @Override
    public String getType(Uri uri) {
        return null;
    }

    @Override
    public Uri insert(Uri uri, ContentValues values) {
        return null;
    }

    @Override
    public int delete(Uri uri, String selection, String[] selectionArgs) {
        return 0;
    }

    @Override
    public int update(Uri uri, ContentValues values, String selection, String[] selectionArgs) {
        return 0;
    }
}
