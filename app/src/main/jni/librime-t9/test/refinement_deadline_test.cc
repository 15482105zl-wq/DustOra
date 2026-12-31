// The refinement's hard top and the second opinion's switch mirror (2026-12-31).
//
// The hard top: from when a refinement began, nothing in it runs past kT9RefineHardMs, search or no
// search. Before, the only clock was the search's, so a refinement that never opened one (short
// input, the search declined, nine keys' own path) had no time limit in the second model or in
// synchronous scoring. The predicate is header-only so it can be checked here; the scorer's stop
// checks (SecondHasToStop, T9ScoreSentencesSync, T9ScoreBeginnings) all include it.
//
// The switch mirror: t9_second.off beside t9_second.onnx means the app's second-opinion switch is
// off — the model is not loaded, and let go if resident. No marker means on (older apps write none).
#include <gtest/gtest.h>

#include <filesystem>
#include <fstream>

#include "t9_second_switch.h"
#include "t9_sentence_scorer.h"

TEST(RefinementDeadline, HardTopIs280FromTheRefinementStart) {
  EXPECT_EQ(rime::kT9RefineHardMs, 280.0);
  // Inside the allowance, and at its edge: not up yet.
  EXPECT_FALSE(rime::T9RefineHardTimeUp(true, true, 0));
  EXPECT_FALSE(rime::T9RefineHardTimeUp(true, true, 279));
  EXPECT_FALSE(rime::T9RefineHardTimeUp(true, true, 280));
  // Past it: up, however the refinement got there (no search is not an exemption).
  EXPECT_TRUE(rime::T9RefineHardTimeUp(true, true, 281));
  EXPECT_TRUE(rime::T9RefineHardTimeUp(true, true, 5000));
}

TEST(RefinementDeadline, NoRefinementNoHardTop) {
  // A single word's choice is no refinement; its own call allowance is the scorer's, not this.
  EXPECT_FALSE(rime::T9RefineHardTimeUp(true, false, 5000));
  // Host replays are not timed: their runs must not depend on the machine's speed.
  EXPECT_FALSE(rime::T9RefineHardTimeUp(false, true, 5000));
}

TEST(SecondSwitch, MarkerBesideTheModelMeansOff) {
  const auto dir = std::filesystem::temp_directory_path() / "cyime_second_switch_test";
  std::filesystem::remove_all(dir);
  std::filesystem::create_directories(dir);
  const auto model = dir / "t9_second.onnx";
  std::ofstream(model) << "model";

  // No marker: on (an older app that writes none keeps working).
  EXPECT_FALSE(rime::T9SecondSwitchedOff(model));

  // Marker present: off, whatever it contains.
  std::ofstream(dir / rime::kT9SecondOffMarker) << "off\n";
  EXPECT_TRUE(rime::T9SecondSwitchedOff(model));

  // Marker removed: on again.
  std::filesystem::remove(dir / rime::kT9SecondOffMarker);
  EXPECT_FALSE(rime::T9SecondSwitchedOff(model));

  std::filesystem::remove_all(dir);
}
