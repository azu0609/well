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
      version = (nixpkgs.lib.importTOML ./Cargo.toml).workspace.package.version;
      rust = each (
        system:
        let
          pkgs = pkgsFor system;
          craneLib = crane.mkLib pkgs;
          common = {
            pname = "well";
            inherit version;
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
          android = import ./android/shell.nix {
            inherit version;
            pkgs = import nixpkgs {
              inherit system;
              config = {
                allowUnfree = true;
                android_sdk.accept_license = true;
              };
            };
            formatter = treefmt.${system}.config.build.wrapper;
          };
        }
      );
    };
}
