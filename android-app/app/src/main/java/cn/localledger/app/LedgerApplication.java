package cn.localledger.app;

import android.app.Application;

/** Installs global application lifecycle protections such as AppLock. */
public final class LedgerApplication extends Application {
  @Override
  public void onCreate() {
    super.onCreate();
    AppLock.install(this);
  }
}
