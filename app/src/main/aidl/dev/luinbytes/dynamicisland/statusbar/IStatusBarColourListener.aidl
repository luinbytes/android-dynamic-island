package dev.luinbytes.dynamicisland.statusbar;

oneway interface IStatusBarColourListener {
    /** Whether the app on screen asks for dark icons, for a light background. */
    void onDarkIcons(boolean dark) = 1;
}
