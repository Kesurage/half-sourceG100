package org.libsdl.app;

/**
 * COMPILE-ONLY stub of the SDL activity from the bundled engine source
 * (engine-src/org/libsdl/app/SDLActivity.java, compiled into the engine
 * flavor APK). Referenced so our launcher can address it at compile time;
 * never dexed into the launcher-only flavor.
 *
 * v0.7.8: the engine flavor now ships the STOCK nillerusr SDLActivity
 * verbatim (plus the API-30 storage branch). It exposes no hsg100
 * methods, so this stub is empty - the launcher never touches the
 * engine activity's internals anymore.
 */
public class SDLActivity extends android.app.Activity {
}
