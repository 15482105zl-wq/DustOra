// The second opinion's switch, mirrored for the native side (2026-12-31).
//
// The app's switch (SettingsPreferences.secondOpinionEnabled) mainly gates whether t9_second.onnx is
// installed into the runtime directory at all (CandidateModelAssets.installsToRuntime). That alone is
// not a hard gate: a file left behind by an older build, a backup restore, or a switch flipped while
// the model is already resident would still be loaded and used. So the app also mirrors the switch as
// a marker file beside the model:
//
//   <runtime dir>/t9_second.off   present  -> switch off: never load t9_second.onnx, drop it if resident
//                                 absent   -> switch on (or an older app that writes no marker): as before
//
// The marker's content does not matter; only its presence. The app writes/removes it when the switch
// changes (and on startup, to match the saved switch). Header only; tested in
// test/refinement_deadline_test.cc.
#ifndef CYIME_T9_SECOND_SWITCH_H_
#define CYIME_T9_SECOND_SWITCH_H_

#include <filesystem>
#include <system_error>

namespace rime {

inline constexpr const char* kT9SecondOffMarker = "t9_second.off";

// Whether the switch mirror beside `second_file` (…/t9_second.onnx) says off.
inline bool T9SecondSwitchedOff(const std::filesystem::path& second_file) {
  std::error_code error;
  return std::filesystem::is_regular_file(second_file.parent_path() / kT9SecondOffMarker, error);
}

}  // namespace rime

#endif  // CYIME_T9_SECOND_SWITCH_H_
