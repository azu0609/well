{
  description = "well — a session is a file, an agent is a process";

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
          inherit (pkgs.lib) makeBinPath;
        in
        rec {
          well = pkgs.rustPlatform.buildRustPackage {
            pname = "well";
            version = "0.1.0";
            src = pkgs.lib.fileset.toSource {
              root = ./.;
              fileset = pkgs.lib.fileset.unions [
                ./crates
                ./doc
                ./Cargo.toml
                ./Cargo.lock
              ];
            };
            cargoLock.lockFile = ./Cargo.lock;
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
              for program in well well-tui well-serve; do
                wrapProgram $out/bin/$program --prefix XDG_DATA_DIRS : $out/share --prefix PATH : $out/bin:${
                  makeBinPath [
                    pkgs.bash
                    pkgs.coreutils
                    pkgs.curl
                    pkgs.jq
                    pkgs.ripgrep
                  ]
                }
              done
              for helper in well-sessions well-tree; do
                install -Dm755 -t $out/libexec/well $out/bin/$helper
                rm $out/bin/$helper
              done
              for script in crates/tui/libexec/*; do
                install -Dm755 $script $out/libexec/well/''${script##*/}
                wrapProgram $out/libexec/well/''${script##*/} --prefix PATH : $out/libexec/well:$out/bin:${
                  makeBinPath (
                    with pkgs;
                    [
                      coreutils
                      findutils
                      gawk
                      gnused
                      curl
                      jq
                    ]
                  )
                }
              done
            '';
          };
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
              export XDG_DATA_DIRS="$PWD/crates/well/share:$PWD/crates/tui/share:''${XDG_DATA_DIRS:-/usr/local/share:/usr/share}"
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
      );
    };
}
