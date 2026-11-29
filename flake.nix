{
  description = "well — the desktop is the agent harness";

  inputs.nixpkgs.url = "github:NixOS/nixpkgs/nixos-unstable";
  inputs.treefmt-nix = {
    url = "github:numtide/treefmt-nix";
    inputs.nixpkgs.follows = "nixpkgs";
  };

  outputs =
    {
      self,
      nixpkgs,
      treefmt-nix,
    }:
    let
      systems = [
        "x86_64-linux"
        "aarch64-linux"
      ];
      each = nixpkgs.lib.genAttrs systems;
      pkgsFor = system: nixpkgs.legacyPackages.${system};
      treefmt = each (system: treefmt-nix.lib.evalModule (pkgsFor system) ./treefmt.nix);
    in
    {
      formatter = each (system: treefmt.${system}.config.build.wrapper);
      checks = each (system: {
        formatting = treefmt.${system}.config.build.check self;
      });

      packages = each (
        system:
        let
          pkgs = pkgsFor system;
        in
        {
          default = pkgs.rustPlatform.buildRustPackage {
            pname = "well";
            version = "0.1.0";
            src = pkgs.lib.fileset.toSource {
              root = ./.;
              fileset = pkgs.lib.fileset.unions [
                ./src
                ./share
                ./Cargo.toml
                ./Cargo.lock
              ];
            };
            cargoLock.lockFile = ./Cargo.lock;
            nativeBuildInputs = with pkgs; [
              pkg-config
              wrapGAppsHook4
            ];
            buildInputs = [ pkgs.gtk4 ];
            postInstall = ''
              cp -r share $out/
            '';
            preFixup = ''
              gappsWrapperArgs+=(--prefix PATH : ${
                pkgs.lib.makeBinPath [
                  pkgs.bash
                  pkgs.curl
                ]
              })
            '';
          };
        }
      );

      devShells = each (
        system:
        let
          pkgs = pkgsFor system;
        in
        {
          default = pkgs.mkShell {
            packages = with pkgs; [
              cargo
              rustc
              rust-analyzer
              clippy
              pkg-config
              gtk4
              bash
              curl
              treefmt.${system}.config.build.wrapper
            ];
          };
        }
      );
    };
}
