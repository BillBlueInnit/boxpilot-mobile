// libbox (sing-box) as a module, so library modules can depend on a local .aar.
// Built by scripts/build-libbox.sh.
val aar = file("libbox.aar")
if (!aar.exists()) {
    logger.warn("libbox.aar is missing: run scripts/build-libbox.sh android")
}
configurations.create("default")
artifacts.add("default", aar)
