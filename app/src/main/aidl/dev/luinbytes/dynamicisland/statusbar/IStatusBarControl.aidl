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

    /**
     * Presses one of the phone's own switches. [which] is a PhoneSwitch id and [value] what it is
     * set to. Returns null when Android took it, or what went wrong.
     */
    String setSwitch(int which, int value) = 3;

    /** What `cmd wifi list-networks` prints: the names of the saved networks. Null when it could not be read. */
    String savedNetworks() = 4;
}
