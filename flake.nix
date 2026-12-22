{
  description = "well — a session is a file, an agent is a process";

  inputs.nixpkgs.url = "github:NixOS/nixpkgs/nixos-unstable";
  inputs.treefmt-nix = {
    url = "github:numtide/treefmt-nix";
    inputs.nixpkgs.follows = "nixpkgs";
  };
  inputs.crane.url = "github:ipetkov/crane";

  outputs =
    {
      self,
      nixpkgs,
      treefmt-nix,
      crane,
    }:
    let
      systems = [
        "x86_64-linux"
        "aarch64-linux"
      ];
      each = nixpkgs.lib.genAttrs systems;
      pkgsFor = system: nixpkgs.legacyPackages.${system};
      treefmt = each (system: treefmt-nix.lib.evalModule (pkgsFor system) ./treefmt.nix);
      rust = each (
        system:
        let
          pkgs = pkgsFor system;
          craneLib = crane.mkLib pkgs;
          common = {
            pname = "well";
            version = "0.1.0";
            strictDeps = true;
            src = pkgs.lib.fileset.toSource {
              root = ./.;
              fileset = pkgs.lib.fileset.unions [
                ./crates
                ./doc
                ./Cargo.toml
                ./Cargo.lock
              ];
            };
          };
        in
        {
          inherit craneLib;
          args = common // {
            cargoArtifacts = craneLib.buildDepsOnly common;
          };
        }
      );
    in
    {
      formatter = each (system: treefmt.${system}.config.build.wrapper);
      checks = each (
        system:
        let
          inherit (rust.${system}) craneLib args;
        in
        {
          inherit (self.packages.${system}) well;
          formatting = treefmt.${system}.config.build.check self;
          clippy = craneLib.cargoClippy (
            args
            // {
              cargoClippyExtraArgs = "--all-targets -- --deny warnings";
            }
          );
          test = craneLib.cargoTest args;
        }
      );

      packages = each (
        system:
        let
          pkgs = pkgsFor system;
          inherit (pkgs.lib) makeBinPath;
          inherit (rust.${system}) craneLib args;
        in
        rec {
          commands = pkgs.runCommand "well-commands" { } ''
            mkdir -p $out
            cp -r ${./share} $out/share
          '';
          well = craneLib.buildPackage (
            args
            // {
              doCheck = false;
              env.WELL_COMMIT = self.shortRev or self.dirtyShortRev;
              nativeBuildInputs = with pkgs; [
                makeWrapper
                scdoc
                installShellFiles
              ];
              postInstall = ''
                cp -r crates/tui/share crates/well/share $out/
                for page in well.1 well-tui.1 well.5 well-serve.8; do
                  scdoc < doc/$page.scd > $page
                  installManPage $page
                done
                wrapProgram $out/bin/well-models --prefix PATH : ${makeBinPath [ pkgs.curl ]}
                for program in well well-tui well-serve; do
                  wrapProgram $out/bin/$program --prefix XDG_DATA_DIRS : $out/share --suffix XDG_DATA_DIRS : ${commands}/share --prefix PATH : $out/bin:${
                    makeBinPath [
                      pkgs.bash
                      pkgs.coreutils
                      pkgs.curl
                      pkgs.gawk
                      pkgs.jq
                      pkgs.ripgrep
                    ]
                  }
                done
              '';
            }
          );
          default = well;
        }
      );

      devShells = each (
        system:
        let
          pkgs = pkgsFor system;
        in
        {
          default = pkgs.mkShell {
            shellHook = ''
              export PATH="$PWD/target/debug:$PATH"
              export XDG_DATA_DIRS="$PWD/crates/well/share:$PWD/crates/tui/share:$PWD/share:''${XDG_DATA_DIRS:-/usr/local/share:/usr/share}"
            '';
            packages = with pkgs; [
              cargo
              rustc
              rust-analyzer
              clippy
              bash
              curl
              jq
              ripgrep
              scdoc
              treefmt.${system}.config.build.wrapper
            ];
          };
        }
        // nixpkgs.lib.optionalAttrs (system == "x86_64-linux") {
          android =
            let
              pkgs = import nixpkgs {
                inherit system;
                config = {
                  allowUnfree = true;
                  android_sdk.accept_license = true;
                };
              };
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
                treefmt.${system}.config.build.wrapper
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
              TRANSCRIBE_CATALOG = pkgs.fetchurl {
                url = "https://github.com/handy-computer/transcribe.cpp/releases/download/v0.6.0/catalog.db";
                hash = "sha256-s1gjbvOl1Eoaju10fA8l0FJyoXdVyn1GDib5ydIrkz4=";
              };
              SOLAR_ICONS = pkgs.fetchzip {
                url = "https://registry.npmjs.org/@iconify-json/solar/-/solar-1.2.17.tgz";
                hash = "sha256-gGhymGsI0P6QXeBfaQasVbLN4Y8DNTUsF4WIA/KAkc4=";
              };
              SPDX_LICENSES = "${pkgs.spdx-license-list-data.text}/text";
              GRADLE_OPTS = "-Dorg.gradle.project.android.aapt2FromMavenOverride=${sdk}/build-tools/${buildTools}/aapt2";
            };
        }
      );
    };
}
