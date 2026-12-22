{ pkgs, formatter }:
let
  buildTools = "37.0.0";
  android = pkgs.androidenv.composeAndroidPackages {
    platformVersions = [ "37.2" ];
    buildToolsVersions = [ buildTools ];
    includeNDK = true;
    ndkVersions = [ "30.0.16248370" ];
    cmakeVersions = [ "4.1.2" ];
    includeEmulator = false;
    includeSystemImages = false;
  };
  sdk = "${android.androidsdk}/libexec/android-sdk";
  jdk = pkgs.jdk21;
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
  TRANSCRIBE_CPP = pkgs.fetchFromGitHub {
    owner = "handy-computer";
    repo = "transcribe.cpp";
    tag = "v0.6.0";
    hash = "sha256-ExSBAUURQoSt5wpiyPzTqJWJgsoa3u36v8/FHhbw3nY=";
  };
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
    YaRN = pkgs.fetchurl {
      url = "https://raw.githubusercontent.com/jquesnelle/yarn/995db5b575e75230b3384d658f8b944c9662f775/LICENSE";
      hash = "sha256-w+wA3tIk66qmczc5Ybq8LXnzCBkUiX8zJct5J6diNME=";
    };
  };
  GRADLE_OPTS = "-Dorg.gradle.project.android.aapt2FromMavenOverride=${sdk}/build-tools/${buildTools}/aapt2";
}
