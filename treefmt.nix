{ pkgs, ... }:
let
  toml = pkgs.formats.toml { };
in
{
  projectRootFile = "flake.nix";

  programs = {
    rustfmt = {
      enable = true;
      edition = "2024";
    };
    nixfmt.enable = true;
    taplo = {
      enable = true;
      settings.formatting.column_width = 120;
    };
    ktfmt.enable = true;
  };

  settings.formatter.ktfmt.options = [ "--kotlinlang-style" ];

  settings.formatter.rustfmt.options = [
    "--config-path"
    (toString (
      toml.generate "rustfmt.toml" {
        max_width = 120;
        use_small_heuristics = "Max";
      }
    ))
  ];

  settings.global.excludes = [
    "*.lock"
    "*.md"
    "*.xml"
    "*.desktop"
    "*.properties"
  ];
}
