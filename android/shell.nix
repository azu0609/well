{
  pkgs,
  formatter,
  version,
}:
let
  jdk = pkgs.jdk21;
  versions = {
    well = version;
    api = "37";
    minorApi = "2";
    buildTools = "37.0.0";
    java = pkgs.lib.versions.major jdk.version;
  };
  android = pkgs.androidenv.composeAndroidPackages {
    platformVersions = [ "${versions.api}.${versions.minorApi}" ];
    buildToolsVersions = [ versions.buildTools ];
    includeEmulator = false;
    includeSystemImages = false;
  };
  sdk = "${android.androidsdk}/libexec/android-sdk";
in
pkgs.mkShell {
  packages = [
    android.androidsdk
    jdk
    pkgs.gradle_9
    formatter
  ];
  ANDROID_HOME = sdk;
  ANDROID_SDK_ROOT = sdk;
  JAVA_HOME = jdk.home;
  NIX_VERSIONS = (pkgs.formats.toml { }).generate "nix.versions.toml" { inherit versions; };
  SOLAR_ICONS = pkgs.fetchzip {
    url = "https://registry.npmjs.org/@iconify-json/solar/-/solar-1.2.18.tgz";
    hash = "sha256-yBh+QV5cwTLFYNhtbgSVg/uaMEzTEsVygB7u88YiQCk=";
  };
  SPDX_LICENSES = "${pkgs.spdx-license-list-data.text}/text";
  NOTICES = pkgs.linkFarm "notices" {
    MaterialKolor = pkgs.fetchurl {
      url = "https://raw.githubusercontent.com/jordond/materialkolor/6.1.0/LICENSE";
      hash = "sha256-OmfmlofM2M/bfxhNL46fm3y5GzmUloY7i+eaDkXTJLc=";
    };
  };
  GRADLE_OPTS = "-Dorg.gradle.project.android.aapt2FromMavenOverride=${sdk}/build-tools/${versions.buildTools}/aapt2";
}
