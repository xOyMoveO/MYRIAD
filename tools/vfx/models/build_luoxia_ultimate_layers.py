"""Keep the original command as a shortcut to the shared Luoxia sprite generator."""
from pathlib import Path
import subprocess


if __name__ == "__main__":
    subprocess.run(["java", "tools/vfx/textures/DrawLuoxia.java"],
                   cwd=Path(__file__).resolve().parents[3], check=True)
