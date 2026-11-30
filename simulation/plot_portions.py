"""
SIM-1.4: GRAPH OF THE SUGGESTED FOOD OVER 30 DAYS.

One row per pet:
  - left:  active minutes each day (the collar's data, SIM-1.1)
  - right: food per day suggested by the app's rules (SIM-1.2), inside the
           +/-10% safe band around the vet formula. Red marks = the days that
           were unsafe BEFORE the SIM-1.3 fix (rounding pushed them past 10%).
Saved in results/portion_safety.png for the testing document.
"""

import os

import matplotlib.pyplot as plt

from count_unsafe_days import run_pet, base_grams_per_day, SAFE_BAND
from generate_activity_days import PETS

TEAL = "#0D9488"        # the app's primary colour
ORANGE = "#EA580C"      # the app's accent colour
BAND = "#CCFBF1"        # the app's light teal
RED = "#BA1A1A"         # the app's warning red
GREY = "#475569"


def main():
    fig, axes = plt.subplots(len(PETS), 2, figsize=(11, 8.5), sharex=True,
                             gridspec_kw={"width_ratios": [1, 1.4]})
    for row, pet in enumerate(PETS):
        base, after = run_pet(pet, seed=row + 1, fixed=True)
        _, before = run_pet(pet, seed=row + 1, fixed=False)
        days = [r["day"] for r in after]

        # Left: active minutes (None = collar off that day, no bar)
        ax = axes[row][0]
        minutes = [r["minutes"] if r["minutes"] is not None else 0 for r in after]
        ax.bar(days, minutes, color=ORANGE, width=0.7)
        ax.set_ylabel("Active min", color=GREY)
        ax.set_title(pet["name"], loc="left", fontsize=11, fontweight="bold")

        # Right: food per day, with the safe band
        ax = axes[row][1]
        middle = base_grams_per_day(pet, base)
        ax.axhspan(middle * (1 - SAFE_BAND), middle * (1 + SAFE_BAND), color=BAND, zorder=0,
                   label="Safe: formula ±10%")
        ax.axhline(middle, color=GREY, linestyle="--", linewidth=1, label="Vet formula (ABF-1)")
        ax.plot(days, [r["grams_per_day"] for r in after], color=TEAL, linewidth=2,
                marker="o", markersize=4, label="App's suggestion (after fix)")
        bad = [r for r in before if r["problem"]]
        if bad:
            ax.scatter([r["day"] for r in bad], [r["grams_per_day"] for r in bad], color=RED,
                       marker="x", s=50, zorder=5, label="Unsafe before the fix")
        ax.set_ylabel("Food (g/day)", color=GREY)
        ax.set_title(f"{base} kcal/day, {pet['kcal_per_gram']} kcal/g, {pet['meals']} meals",
                     loc="left", fontsize=10, color=GREY)

    for ax in axes.flat:
        for side in ("top", "right"):
            ax.spines[side].set_visible(False)
        ax.grid(axis="y", color="#E2E8F0", linewidth=0.8)
        ax.set_axisbelow(True)
    axes[-1][0].set_xlabel("Day")
    axes[-1][1].set_xlabel("Day")
    axes[0][1].legend(loc="upper right", fontsize=8, frameon=False, ncol=2)
    fig.suptitle("SIM-1: suggested food stays within ±10% of the vet formula", fontsize=13,
                 fontweight="bold", x=0.01, ha="left")
    fig.tight_layout()

    out = os.path.join(os.path.dirname(os.path.abspath(__file__)), "results", "portion_safety.png")
    fig.savefig(out, dpi=150)
    print("Saved", out)


if __name__ == "__main__":
    main()
