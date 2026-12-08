// Recognizable 3D Phnom Penh Architectural Landmarks with LOD0-LOD3.
#pragma once

#include <vector>

#include "core_game.h"
#include "mesh_system.h"

namespace pp {

struct LandmarkInstance {
  LODGroup lodGroup;
  V3 worldPos = {0, 0, 0};
  float yaw = 0.0f;
  double lat = 0.0;
  double lon = 0.0;
};

class LandmarkLibrary {
 public:
  void buildAll(const Game& game);
  const std::vector<LandmarkInstance>& instances() const { return landmarks_; }

 private:
  std::vector<LandmarkInstance> landmarks_;
};

}  // namespace pp
