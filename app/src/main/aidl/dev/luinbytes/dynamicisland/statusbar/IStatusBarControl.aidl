package dev.luinbytes.dynamicisland.statusbar;

/** Implemented by StatusBarControlService, which Shizuku runs with shell rights. */
interface IStatusBarControl {
    /** Shizuku's own transaction for "clean up and exit". */
    void destroy() = 16777114;

    /**
     * Hides the clock and icons of the phone's status bar for as long as [owner] lives.
     * Returns null when done, or what went wrong.
     */
    String hide(IBinder owner) = 1;

    /** Gives the phone its own status bar back. Returns null when done, or what went wrong. */
    String restore() = 2;

    /** Pull down the phone's own shade. Return null when done, or what went wrong. */
    String openNotifications() = 3;
    String openQuickSettings() = 4;
}
