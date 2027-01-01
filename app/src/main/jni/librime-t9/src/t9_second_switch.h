// The second opinion's switch, mirrored for the native side (2026-12-31, 2.0.67).
//
// Only the "on" marker counts (5.10): <runtime dir>/t9_second.enabled present means the app's
// new-engine and second-opinion switches are both on. Missing marker means off — a leftover
// t9_second.onnx from an older build, a backup restore, or a failed marker write must never
// load by default. The old t9_second.off marker is no longer read.
#ifndef CYIME_T9_SECOND_SWITCH_H_
#define CYIME_T9_SECOND_SWITCH_H_

#include <filesystem>
#include <system_error>

namespace rime {

inline constexpr const char* kT9SecondEnabledMarker = "t9_second.enabled";

// Whether the switch mirror beside `second_file` (.../t9_second.onnx) says on.
inline bool T9SecondSwitchedOn(const std::filesystem::path& second_file) {
  std::error_code error;
  return std::filesystem::is_regular_file(second_file.parent_path() / kT9SecondEnabledMarker, error);
}

inline bool T9SecondSwitchedOff(const std::filesystem::path& second_file) {
  return !T9SecondSwitchedOn(second_file);
}

}  // namespace rime

#endif  // CYIME_T9_SECOND_SWITCH_H_
