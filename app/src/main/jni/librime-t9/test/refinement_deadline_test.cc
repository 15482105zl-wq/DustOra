// The refinement's hard top and the second opinion's switch mirror (2026-12-31).
//
// The hard top: from when a refinement began, nothing in it runs past kT9RefineHardMs, search or no
// search. Before, the only clock was the search's, so a refinement that never opened one (short
// input, the search declined, nine keys' own path) had no time limit in the second model or in
// synchronous scoring. The predicate is header-only so it can be checked here; the scorer's stop
// checks (SecondHasToStop, T9ScoreSentencesSync, T9ScoreBeginnings) all include it.
//
// The switch mirror (5.10): only the "on" marker counts. t9_second.enabled beside t9_second.onnx
// means on; missing marker means off, and a leftover t9_second.off is ignored.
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

TEST(SecondSwitch, OnlyTheEnabledMarkerMeansOn) {
  const auto dir = std::filesystem::temp_directory_path() / "cyime_second_switch_test";
  std::filesystem::remove_all(dir);
  std::filesystem::create_directories(dir);
  const auto model = dir / "t9_second.onnx";
  std::ofstream(model) << "model";

  // No marker: off (missing marker defaults off).
  EXPECT_TRUE(rime::T9SecondSwitchedOff(model));
  EXPECT_FALSE(rime::T9SecondSwitchedOn(model));

  // A leftover old .off marker does not turn it on.
  std::ofstream(dir / "t9_second.off") << "off\n";
  EXPECT_TRUE(rime::T9SecondSwitchedOff(model));

  // Enabled marker present: on, whatever it contains.
  std::ofstream(dir / rime::kT9SecondEnabledMarker) << "1\n";
  EXPECT_TRUE(rime::T9SecondSwitchedOn(model));
  EXPECT_FALSE(rime::T9SecondSwitchedOff(model));

  // Enabled marker removed: off again.
  std::filesystem::remove(dir / rime::kT9SecondEnabledMarker);
  EXPECT_TRUE(rime::T9SecondSwitchedOff(model));

  std::filesystem::remove_all(dir);
}
