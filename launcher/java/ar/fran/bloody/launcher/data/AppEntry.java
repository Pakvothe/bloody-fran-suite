package ar.fran.bloody.launcher.data;

import android.content.ComponentName;
import android.os.UserHandle;

/** One entry of the drawer. */
public final class AppEntry {
    /**
     * How settings name it: "package/class" for the main user, with "#serial" for a work or other profile. Serial
     * numbers, unlike user ids, are never reused.
     */
    public final String key;
    public final ComponentName component;
    public final UserHandle user;
    /** The app's own name. */
    public final String label;
    public final boolean system;
    /** How notifications and usage name it. */
    public final String dotKey;
    /** Another profile's app: usage statistics do not cover it. */
    public final boolean profile;

    public AppEntry(String key, ComponentName component, UserHandle user, String label, boolean system) {
        this.key = key;
        this.component = component;
        this.user = user;
        this.label = label;
        this.system = system;
        int hash = key.indexOf('#');
        profile = hash >= 0;
        dotKey = profile ? component.getPackageName() + key.substring(hash) : component.getPackageName();
    }

    public String packageName() {
        return component.getPackageName();
    }
}
