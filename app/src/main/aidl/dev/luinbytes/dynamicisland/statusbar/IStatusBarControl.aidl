package dev.luinbytes.dynamicisland.statusbar;

import dev.luinbytes.dynamicisland.statusbar.IStatusBarColourListener;

/** Implemented by StatusBarControlService, which Shizuku runs with shell rights. */
interface IStatusBarControl {
    /** Shizuku's own transaction for "clean up and exit". */
    void destroy() = 16777114;

    /**
     * Hides the clock and icons of the phone's status bar and starts reporting its icon colour.
     * Returns null when done, or what went wrong.
     */
    String hide(IStatusBarColourListener owner) = 1;

    /** Gives the phone its own status bar back. Returns null when done, or what went wrong. */
    String restore() = 2;
}
