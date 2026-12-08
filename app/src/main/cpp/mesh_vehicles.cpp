#include "mesh_vehicles.h"

#include <algorithm>
#include <cmath>

namespace pp {
namespace {

// Helper to build a 3D steering wheel at (cx, cy, cz) tilted toward driver.
void addSteeringWheel(MeshBuilder& mb, V3 center, float radius, int lod) {
  if (lod >= LOD2) return;
  M4 tilt = matMul(matTranslate(center), matRotX(-0.52f));
  mb.setMaterial(mat::darkTrim());
  // Steering column
  mb.addCylinder(v3(0, 0, 0), radius * 0.14f, radius * 0.12f, 0.28f,
                 lod == LOD0 ? 8 : 6, true, true, &tilt);
  // Rim ring approximated with segmented boxes for clean mobile triangle count
  int segs = (lod == LOD0) ? 10 : 6;
  for (int i = 0; i < segs; i++) {
    float a = (static_cast<float>(i) / segs) * 6.2831853f;
    M4 segXform = matMul(tilt, matRotY(a));
    mb.addBox(v3(0, 0.28f, radius), v3(radius * 0.65f, 0.032f, 0.032f), &segXform);
  }
  // Center hub + spokes
  mb.addBox(v3(0, 0.28f, 0), v3(radius * 1.8f, 0.025f, 0.04f), &tilt);
}

// Helper to build a car/truck seat.
void addSeat(MeshBuilder& mb, V3 base, float width, int lod) {
  if (lod >= LOD2) return;
  mb.setMaterial(mat::interiorSeat());
  mb.addBeveledBox(base + v3(0, 0.08f, 0), v3(width, 0.14f, 0.46f), 0.025f);
  M4 backRot = matMul(matTranslate(base + v3(0, 0.34f, -0.18f)), matRotX(-0.18f));
  mb.addBeveledBox(v3(0, 0, 0), v3(width * 0.94f, 0.52f, 0.12f), 0.025f, &backRot);
  if (lod == LOD0) {
    mb.addBeveledBox(base + v3(0, 0.66f, -0.23f), v3(width * 0.50f, 0.16f, 0.09f), 0.02f);
  }
}

void buildFourWheelCarBody(MeshData& out, int lod, V3 paintColor, float len, float wid,
                           float bodyH, float cabinH, float hoodLen, float trunkLen,
                           bool isSuv, bool isPickup) {
  MeshBuilder mb(out);
  float hw = wid * 0.5f;
  float hl = len * 0.5f;
  float groundClear = isSuv ? 0.28f : 0.22f;

  if (lod == LOD3) {
    // LOD3: Genuine 3D stepped 2-box silhouette (body + cabin), ~24 tris
    mb.setMaterial(mat::carPaint(paintColor));
    mb.addBox(v3(0, groundClear + bodyH * 0.5f, 0), v3(wid, bodyH, len));
    float cabLen = len - hoodLen - trunkLen;
    float cabZ = -hl + trunkLen + cabLen * 0.5f;
    mb.setMaterial(mat::glass());
    mb.addBox(v3(0, groundClear + bodyH + cabinH * 0.5f, cabZ),
              v3(wid * 0.86f, cabinH, cabLen));
    return;
  }

  float bev = (lod == LOD0) ? 0.055f : 0.03f;

  // Lower chassis / rocker panels & wheel well skirts
  mb.setMaterial(mat::darkTrim());
  mb.addBox(v3(0, groundClear + 0.08f, 0), v3(wid * 0.96f, 0.16f, len * 0.94f));

  // Front & rear bumpers
  mb.addBeveledBox(v3(0, groundClear + 0.14f, hl - 0.06f), v3(wid * 0.98f, 0.24f, 0.18f), bev);
  mb.addBeveledBox(v3(0, groundClear + 0.15f, -hl + 0.06f), v3(wid * 0.98f, 0.24f, 0.18f), bev);

  // Main body shell
  mb.setMaterial(mat::carPaint(paintColor));
  if (isPickup) {
    // Cab + separate open cargo bed
    float bedLen = len * 0.38f;
    float cabBodyLen = len - bedLen - 0.08f;
    float cabBodyZ = hl - cabBodyLen * 0.5f;
    float bedZ = -hl + bedLen * 0.5f;
    mb.addBeveledBox(v3(0, groundClear + bodyH * 0.5f, cabBodyZ),
                     v3(wid, bodyH, cabBodyLen), bev);
    // Bed floor + 3 walls
    mb.addBox(v3(0, groundClear + 0.14f, bedZ), v3(wid, 0.14f, bedLen));
    mb.addBeveledBox(v3(-hw + 0.07f, groundClear + bodyH * 0.52f, bedZ),
                     v3(0.14f, bodyH * 0.85f, bedLen), bev * 0.6f);
    mb.addBeveledBox(v3(hw - 0.07f, groundClear + bodyH * 0.52f, bedZ),
                     v3(0.14f, bodyH * 0.85f, bedLen), bev * 0.6f);
    mb.addBeveledBox(v3(0, groundClear + bodyH * 0.52f, -hl + 0.07f),
                     v3(wid, bodyH * 0.85f, 0.14f), bev * 0.6f);
  } else {
    mb.addBeveledBox(v3(0, groundClear + bodyH * 0.5f, 0), v3(wid, bodyH, len * 0.96f), bev);
  }

  // Sculpted hood & grille
  mb.setMaterial(mat::carPaint(paintColor * 1.03f));
  mb.addBeveledBox(v3(0, groundClear + bodyH + 0.02f, hl - hoodLen * 0.5f - 0.04f),
                   v3(wid * 0.88f, 0.08f, hoodLen * 0.88f), bev * 0.5f);
  mb.setMaterial(mat::chrome());
  mb.addBox(v3(0, groundClear + bodyH * 0.55f, hl - 0.02f), v3(wid * 0.46f, bodyH * 0.36f, 0.06f));

  // Headlights & brake lights
  mb.setMaterial(mat::headlight());
  mb.addBox(v3(-hw + 0.24f, groundClear + bodyH * 0.62f, hl - 0.01f), v3(0.28f, 0.14f, 0.05f));
  mb.addBox(v3(hw - 0.24f, groundClear + bodyH * 0.62f, hl - 0.01f), v3(0.28f, 0.14f, 0.05f));

  mb.setMaterial(mat::brakeLight());
  mb.addBox(v3(-hw + 0.22f, groundClear + bodyH * 0.66f, -hl + 0.01f), v3(0.30f, 0.14f, 0.05f));
  mb.addBox(v3(hw - 0.22f, groundClear + bodyH * 0.66f, -hl + 0.01f), v3(0.30f, 0.14f, 0.05f));

  // Cabin pillars, roof, windows, and interior
  float cabLen = len - hoodLen - trunkLen;
  float cabZ = -hl + trunkLen + cabLen * 0.5f;
  float cabBaseY = groundClear + bodyH;
  float roofY = cabBaseY + cabinH;

  // Interior floor, dashboard, steering wheel, and seats
  if (lod <= LOD1) {
    mb.setMaterial(mat::darkTrim());
    mb.addBox(v3(0, cabBaseY - 0.08f, cabZ + cabLen * 0.36f),
              v3(wid * 0.82f, 0.20f, 0.36f));
    addSteeringWheel(mb, v3(-hw * 0.42f, cabBaseY - 0.04f, cabZ + cabLen * 0.24f), 0.18f, lod);
    addSeat(mb, v3(-hw * 0.42f, cabBaseY - 0.24f, cabZ + 0.05f), 0.48f, lod);
    addSeat(mb, v3(hw * 0.42f, cabBaseY - 0.24f, cabZ + 0.05f), 0.48f, lod);
    if (!isPickup && cabLen > 1.7f) {
      addSeat(mb, v3(0, cabBaseY - 0.24f, cabZ - cabLen * 0.28f), wid * 0.72f, lod);
    }
  }

  // Tinted glass greenhouse
  mb.setMaterial(mat::glass());
  mb.addBeveledBox(v3(0, cabBaseY + cabinH * 0.46f, cabZ),
                   v3(wid * 0.84f, cabinH * 0.88f, cabLen * 0.92f), 0.04f);

  // Roof panel & pillars (A, B, C)
  mb.setMaterial(mat::carPaint(paintColor));
  mb.addBeveledBox(v3(0, roofY - 0.04f, cabZ - 0.03f),
                   v3(wid * 0.86f, 0.09f, cabLen * 0.86f), 0.03f);

  // A-pillars (front), B-pillars (center), C-pillars (rear)
  float pillarW = 0.09f;
  for (float sx : {-1.0f, 1.0f}) {
    float px = sx * (wid * 0.42f);
    M4 aPil = matMul(matTranslate(v3(px, cabBaseY + cabinH * 0.48f, cabZ + cabLen * 0.42f)),
                     matRotX(0.38f));
    mb.addBox(v3(0, 0, 0), v3(pillarW, cabinH * 1.05f, 0.09f), &aPil);
    mb.addBox(v3(px, cabBaseY + cabinH * 0.48f, cabZ), v3(pillarW, cabinH * 0.96f, 0.11f));
    M4 cPil = matMul(matTranslate(v3(px, cabBaseY + cabinH * 0.48f, cabZ - cabLen * 0.42f)),
                     matRotX(isSuv ? -0.15f : -0.40f));
    mb.addBox(v3(0, 0, 0), v3(pillarW, cabinH * 1.02f, 0.12f), &cPil);

    // Doors, handles & side mirrors at LOD0/LOD1
    if (lod <= LOD1) {
      mb.setMaterial(mat::chrome());
      mb.addBox(v3(sx * (hw + 0.01f), groundClear + bodyH * 0.78f, cabZ + 0.12f),
                v3(0.03f, 0.035f, 0.14f));
      if (lod == LOD0) {
        mb.setMaterial(mat::carPaint(paintColor));
        mb.addBeveledBox(v3(sx * (hw + 0.10f), cabBaseY + 0.08f, cabZ + cabLen * 0.36f),
                         v3(0.18f, 0.10f, 0.08f), 0.02f);
      }
      mb.setMaterial(mat::carPaint(paintColor));
    }
  }

  // SUV roof rails & spare/exhaust details
  if (isSuv && lod <= LOD1) {
    mb.setMaterial(mat::darkTrim());
    for (float sx : {-1.0f, 1.0f}) {
      mb.addBox(v3(sx * wid * 0.34f, roofY + 0.04f, cabZ - 0.05f),
                v3(0.05f, 0.05f, cabLen * 0.78f));
    }
  }
  if (lod == LOD0) {
    mb.setMaterial(mat::chrome());
    mb.addCylinder(v3(hw * 0.52f, groundClear + 0.06f, -hl - 0.02f), 0.04f, 0.04f, 0.14f, 8);
  }
}

void buildTukTukBody(MeshData& out, int lod) {
  MeshBuilder mb(out);
  if (lod == LOD3) {
    mb.setMaterial(mat::carPaint({0.10f, 0.48f, 0.24f}));
    mb.addBox(v3(0, 0.90f, 0), v3(1.40f, 1.50f, 2.95f));
    return;
  }

  // Lower chassis frame
  mb.setMaterial(mat::darkTrim());
  mb.addBox(v3(0, 0.34f, -0.10f), v3(1.24f, 0.14f, 2.40f));

  // Front Honda-style motorcycle towing the Cambodian Remorque carriage
  mb.setMaterial(mat::darkTrim());
  mb.addBox(v3(0, 0.52f, 0.72f), v3(0.26f, 0.32f, 0.72f));
  mb.setMaterial(mat::carPaint({0.78f, 0.12f, 0.14f}));
  mb.addBeveledBox(v3(0, 0.78f, 0.98f), v3(0.38f, 0.34f, 0.36f), 0.04f);
  mb.setMaterial(mat::interiorSeat());
  mb.addBeveledBox(v3(0, 0.74f, 0.42f), v3(0.32f, 0.12f, 0.52f), 0.03f);
  mb.setMaterial(mat::chrome());
  mb.addBox(v3(0, 1.02f, 0.86f), v3(0.68f, 0.04f, 0.04f));

  // Red & Gold Cambodian Remorque rear passenger carriage
  mb.setMaterial(mat::carPaint({0.76f, 0.10f, 0.12f}));
  mb.addBeveledBox(v3(0, 0.62f, -0.74f), v3(1.36f, 0.50f, 1.32f), 0.04f);
  mb.setMaterial(mat::gold());
  mb.addBox(v3(0, 0.88f, -0.74f), v3(1.38f, 0.06f, 1.34f));
  addSeat(mb, v3(0, 0.54f, -0.96f), 1.16f, lod);

  // Canopy roof & 4 steel support poles
  mb.setMaterial(mat::steel());
  for (float sx : {-0.60f, 0.60f}) {
    for (float sz : {-0.14f, -1.34f}) {
      mb.addCylinder(v3(sx, 0.84f, sz), 0.024f, 0.024f, 0.96f, lod == LOD0 ? 8 : 5);
    }
  }
  mb.setMaterial(mat::fabric({0.80f, 0.14f, 0.14f}));
  mb.addBeveledBox(v3(0, 1.82f, -0.74f), v3(1.40f, 0.11f, 1.48f), 0.05f);

  // Headlight & tail lights
  mb.setMaterial(mat::headlight());
  mb.addCylinder(v3(0, 0.84f, 1.26f), 0.09f, 0.09f, 0.06f, 8);
  mb.setMaterial(mat::brakeLight());
  mb.addBox(v3(-0.48f, 0.62f, -1.42f), v3(0.16f, 0.10f, 0.04f));
  mb.addBox(v3(0.48f, 0.62f, -1.42f), v3(0.16f, 0.10f, 0.04f));
}

void buildMotoBody(MeshData& out, int lod) {
  MeshBuilder mb(out);
  if (lod == LOD3) {
    mb.setMaterial(mat::carPaint({0.78f, 0.16f, 0.14f}));
    mb.addBox(v3(0, 0.68f, 0), v3(0.46f, 0.85f, 1.85f));
    return;
  }
  // Frame & engine block
  mb.setMaterial(mat::steel());
  mb.addBox(v3(0, 0.52f, 0.0f), v3(0.28f, 0.36f, 0.95f));
  // Fuel tank & fairing
  mb.setMaterial(mat::carPaint({0.80f, 0.16f, 0.14f}));
  mb.addBeveledBox(v3(0, 0.80f, 0.24f), v3(0.32f, 0.24f, 0.52f), 0.05f);
  mb.addBeveledBox(v3(0, 0.78f, 0.62f), v3(0.38f, 0.36f, 0.28f), 0.04f);
  // Saddle seat
  mb.setMaterial(mat::interiorSeat());
  mb.addBeveledBox(v3(0, 0.76f, -0.32f), v3(0.28f, 0.12f, 0.68f), 0.04f);
  // Front fork & handlebars
  mb.setMaterial(mat::chrome());
  M4 forkRot = matMul(matTranslate(v3(0, 0.72f, 0.62f)), matRotX(0.35f));
  mb.addCylinder(v3(-0.08f, -0.35f, 0), 0.025f, 0.025f, 0.72f, 6, true, true, &forkRot);
  mb.addCylinder(v3(0.08f, -0.35f, 0), 0.025f, 0.025f, 0.72f, 6, true, true, &forkRot);
  mb.addBox(v3(0, 1.06f, 0.52f), v3(0.68f, 0.04f, 0.04f));
  // Exhaust pipe
  if (lod <= LOD1) {
    mb.addBox(v3(0.20f, 0.34f, -0.45f), v3(0.07f, 0.08f, 0.85f));
  }
  // Headlight & tail light
  mb.setMaterial(mat::headlight());
  mb.addBox(v3(0, 0.90f, 0.78f), v3(0.18f, 0.12f, 0.05f));
  mb.setMaterial(mat::brakeLight());
  mb.addBox(v3(0, 0.76f, -0.82f), v3(0.14f, 0.08f, 0.04f));
}

void buildBusBody(MeshData& out, int lod) {
  MeshBuilder mb(out);
  float len = 10.6f, wid = 2.48f, h = 2.85f;
  float hw = wid * 0.5f, hl = len * 0.5f;
  if (lod == LOD3) {
    mb.setMaterial(mat::carPaint({0.16f, 0.44f, 0.78f}));
    mb.addBox(v3(0, 0.35f + h * 0.5f, 0), v3(wid, h, len));
    return;
  }
  // Lower body & bumpers
  mb.setMaterial(mat::carPaint({0.16f, 0.44f, 0.78f}));
  mb.addBeveledBox(v3(0, 0.36f + 0.65f, 0), v3(wid, 1.30f, len), 0.06f);
  mb.setMaterial(mat::darkTrim());
  mb.addBox(v3(0, 0.42f, hl - 0.05f), v3(wid * 0.98f, 0.26f, 0.16f));
  mb.addBox(v3(0, 0.42f, -hl + 0.05f), v3(wid * 0.98f, 0.26f, 0.16f));

  // Window band + pillars + roof
  mb.setMaterial(mat::glass());
  mb.addBox(v3(0, 0.36f + 1.85f, 0), v3(wid * 0.96f, 1.05f, len * 0.96f));
  mb.setMaterial(mat::carPaint({0.92f, 0.94f, 0.96f}));
  mb.addBeveledBox(v3(0, 0.36f + h - 0.14f, 0), v3(wid, 0.28f, len), 0.05f);

  // Window pillars along sides
  int bays = (lod == LOD0) ? 6 : 4;
  for (int i = 0; i <= bays; i++) {
    float z = -hl + 0.4f + (static_cast<float>(i) / bays) * (len - 0.8f);
    mb.addBox(v3(-hw + 0.03f, 0.36f + 1.85f, z), v3(0.08f, 1.08f, 0.16f));
    mb.addBox(v3(hw - 0.03f, 0.36f + 1.85f, z), v3(0.08f, 1.08f, 0.16f));
  }
  // Roof AC pods
  if (lod <= LOD1) {
    mb.setMaterial(mat::concrete({0.82f, 0.84f, 0.86f}));
    mb.addBeveledBox(v3(0, 0.36f + h + 0.14f, 1.5f), v3(1.50f, 0.28f, 1.80f), 0.04f);
    mb.addBeveledBox(v3(0, 0.36f + h + 0.14f, -2.0f), v3(1.50f, 0.28f, 1.80f), 0.04f);
    // Driver steering wheel & passenger seat rows
    addSteeringWheel(mb, v3(-hw * 0.55f, 1.15f, hl - 0.85f), 0.22f, lod);
    for (int r = 0; r < 4; r++) {
      float sz = hl - 2.0f - r * 1.9f;
      addSeat(mb, v3(-hw * 0.52f, 0.85f, sz), 0.78f, lod);
      addSeat(mb, v3(hw * 0.52f, 0.85f, sz), 0.78f, lod);
    }
  }
  mb.setMaterial(mat::headlight());
  mb.addBox(v3(-hw + 0.28f, 0.72f, hl - 0.01f), v3(0.34f, 0.18f, 0.05f));
  mb.addBox(v3(hw - 0.28f, 0.72f, hl - 0.01f), v3(0.34f, 0.18f, 0.05f));
  mb.setMaterial(mat::brakeLight());
  mb.addBox(v3(-hw + 0.24f, 0.85f, -hl + 0.01f), v3(0.24f, 0.32f, 0.05f));
  mb.addBox(v3(hw - 0.24f, 0.85f, -hl + 0.01f), v3(0.24f, 0.32f, 0.05f));
}

void buildTruckBody(MeshData& out, int lod) {
  MeshBuilder mb(out);
  float len = 7.8f, wid = 2.42f;
  float hw = wid * 0.5f, hl = len * 0.5f;
  if (lod == LOD3) {
    mb.setMaterial(mat::carPaint({0.84f, 0.84f, 0.82f}));
    mb.addBox(v3(0, 1.55f, -0.9f), v3(wid, 2.40f, 5.2f));
    mb.setMaterial(mat::carPaint({0.72f, 0.22f, 0.16f}));
    mb.addBox(v3(0, 1.35f, 2.5f), v3(wid * 0.94f, 2.00f, 2.1f));
    return;
  }
  // Chassis rails
  mb.setMaterial(mat::darkTrim());
  mb.addBox(v3(0, 0.58f, 0), v3(wid * 0.65f, 0.24f, len * 0.94f));

  // Cab-over front cabin
  mb.setMaterial(mat::carPaint({0.74f, 0.22f, 0.16f}));
  mb.addBeveledBox(v3(0, 1.48f, hl - 1.15f), v3(wid * 0.94f, 1.78f, 2.15f), 0.07f);
  mb.setMaterial(mat::glass());
  mb.addBox(v3(0, 1.88f, hl - 0.58f), v3(wid * 0.86f, 0.76f, 1.12f));
  mb.setMaterial(mat::chrome());
  mb.addBox(v3(0, 1.06f, hl - 0.04f), v3(wid * 0.64f, 0.54f, 0.08f));

  if (lod <= LOD1) {
    addSteeringWheel(mb, v3(-hw * 0.45f, 1.46f, hl - 0.95f), 0.24f, lod);
    addSeat(mb, v3(-hw * 0.45f, 1.18f, hl - 1.25f), 0.54f, lod);
    addSeat(mb, v3(hw * 0.45f, 1.18f, hl - 1.25f), 0.54f, lod);
  }

  // Rear cargo box
  mb.setMaterial(mat::concrete({0.86f, 0.86f, 0.84f}));
  mb.addBeveledBox(v3(0, 1.96f, -1.15f), v3(wid, 2.48f, 5.10f), 0.05f);

  mb.setMaterial(mat::headlight());
  mb.addBox(v3(-hw + 0.26f, 0.78f, hl - 0.02f), v3(0.30f, 0.16f, 0.05f));
  mb.addBox(v3(hw - 0.26f, 0.78f, hl - 0.02f), v3(0.30f, 0.16f, 0.05f));
  mb.setMaterial(mat::brakeLight());
  mb.addBox(v3(-hw + 0.26f, 0.72f, -hl + 0.02f), v3(0.28f, 0.14f, 0.05f));
  mb.addBox(v3(hw - 0.26f, 0.72f, -hl + 0.02f), v3(0.28f, 0.14f, 0.05f));
}

void buildWheelLODs(LODGroup& wheelGroup, float radius, float width) {
  wheelGroup.name = "wheel";
  int segs[LOD_COUNT] = {16, 12, 8, 6};
  int spokes[LOD_COUNT] = {5, 5, 3, 0};
  for (int l = 0; l < LOD_COUNT; l++) {
    MeshBuilder mb(wheelGroup.lods[l]);
    mb.addWheel(v3(0, 0, 0), radius, width, segs[l], 0.58f, spokes[l]);
    wheelGroup.lods[l].computeBounds();
  }
}

}  // namespace

void VehicleMeshLibrary::buildAll() {
  assets_.clear();
  assets_.resize(VEH_MODEL_COUNT);

  // 0: VEH_SUV
  {
    VehicleAsset& a = assets_[VEH_SUV];
    a.body.name = "SUV";
    for (int l = 0; l < LOD_COUNT; l++) {
      buildFourWheelCarBody(a.body.lods[l], l, {0.84f, 0.85f, 0.88f},
                            4.85f, 1.90f, 0.68f, 0.74f, 1.25f, 0.48f, true, false);
      a.body.lods[l].computeBounds();
    }
    buildWheelLODs(a.wheel, 0.39f, 0.26f);
    a.wheels = {
        {{-0.86f, 0.39f, 1.48f}, 0.39f, 0.26f, true},
        {{0.86f, 0.39f, 1.48f}, 0.39f, 0.26f, true},
        {{-0.86f, 0.39f, -1.46f}, 0.39f, 0.26f, false},
        {{0.86f, 0.39f, -1.46f}, 0.39f, 0.26f, false},
    };
    a.collision = {{0, 0.86f, 0}, {0.95f, 0.86f, 2.45f}};
  }

  // 1: VEH_SEDAN
  {
    VehicleAsset& a = assets_[VEH_SEDAN];
    a.body.name = "Sedan";
    for (int l = 0; l < LOD_COUNT; l++) {
      buildFourWheelCarBody(a.body.lods[l], l, {0.14f, 0.28f, 0.52f},
                            4.80f, 1.84f, 0.58f, 0.64f, 1.32f, 0.92f, false, false);
      a.body.lods[l].computeBounds();
    }
    buildWheelLODs(a.wheel, 0.34f, 0.22f);
    a.wheels = {
        {{-0.82f, 0.34f, 1.42f}, 0.34f, 0.22f, true},
        {{0.82f, 0.34f, 1.42f}, 0.34f, 0.22f, true},
        {{-0.82f, 0.34f, -1.40f}, 0.34f, 0.22f, false},
        {{0.82f, 0.34f, -1.40f}, 0.34f, 0.22f, false},
    };
    a.collision = {{0, 0.73f, 0}, {0.92f, 0.73f, 2.42f}};
  }

  // 2: VEH_TUKTUK
  {
    VehicleAsset& a = assets_[VEH_TUKTUK];
    a.body.name = "TukTuk";
    for (int l = 0; l < LOD_COUNT; l++) {
      buildTukTukBody(a.body.lods[l], l);
      a.body.lods[l].computeBounds();
    }
    buildWheelLODs(a.wheel, 0.25f, 0.14f);
    a.wheels = {
        {{0.0f, 0.25f, 1.06f}, 0.25f, 0.14f, true},
        {{-0.64f, 0.25f, -0.92f}, 0.25f, 0.14f, false},
        {{0.64f, 0.25f, -0.92f}, 0.25f, 0.14f, false},
    };
    a.collision = {{0, 0.92f, 0}, {0.72f, 0.92f, 1.55f}};
  }

  // 3: VEH_MOTO
  {
    VehicleAsset& a = assets_[VEH_MOTO];
    a.body.name = "Motorcycle";
    for (int l = 0; l < LOD_COUNT; l++) {
      buildMotoBody(a.body.lods[l], l);
      a.body.lods[l].computeBounds();
    }
    buildWheelLODs(a.wheel, 0.30f, 0.11f);
    a.wheels = {
        {{0.0f, 0.30f, 0.68f}, 0.30f, 0.11f, true},
        {{0.0f, 0.30f, -0.66f}, 0.30f, 0.11f, false},
    };
    a.collision = {{0, 0.72f, 0}, {0.39f, 0.72f, 1.00f}};
  }

  // 4: VEH_PICKUP
  {
    VehicleAsset& a = assets_[VEH_PICKUP];
    a.body.name = "Pickup";
    for (int l = 0; l < LOD_COUNT; l++) {
      buildFourWheelCarBody(a.body.lods[l], l, {0.22f, 0.34f, 0.28f},
                            5.30f, 1.92f, 0.74f, 0.74f, 1.32f, 1.85f, false, true);
      a.body.lods[l].computeBounds();
    }
    buildWheelLODs(a.wheel, 0.42f, 0.28f);
    a.wheels = {
        {{-0.88f, 0.42f, 1.68f}, 0.42f, 0.28f, true},
        {{0.88f, 0.42f, 1.68f}, 0.42f, 0.28f, true},
        {{-0.88f, 0.42f, -1.58f}, 0.42f, 0.28f, false},
        {{0.88f, 0.42f, -1.58f}, 0.42f, 0.28f, false},
    };
    a.collision = {{0, 0.93f, 0}, {0.96f, 0.93f, 2.68f}};
  }

  // 5: VEH_BUS
  {
    VehicleAsset& a = assets_[VEH_BUS];
    a.body.name = "Bus";
    for (int l = 0; l < LOD_COUNT; l++) {
      buildBusBody(a.body.lods[l], l);
      a.body.lods[l].computeBounds();
    }
    buildWheelLODs(a.wheel, 0.50f, 0.30f);
    a.wheels = {
        {{-1.10f, 0.50f, 3.30f}, 0.50f, 0.30f, true},
        {{1.10f, 0.50f, 3.30f}, 0.50f, 0.30f, true},
        {{-1.10f, 0.50f, -2.50f}, 0.50f, 0.30f, false},
        {{1.10f, 0.50f, -2.50f}, 0.50f, 0.30f, false},
        {{-1.10f, 0.50f, -3.65f}, 0.50f, 0.30f, false},
        {{1.10f, 0.50f, -3.65f}, 0.50f, 0.30f, false},
    };
    a.collision = {{0, 1.60f, 0}, {1.24f, 1.60f, 5.30f}};
  }

  // 6: VEH_TRUCK
  {
    VehicleAsset& a = assets_[VEH_TRUCK];
    a.body.name = "Truck";
    for (int l = 0; l < LOD_COUNT; l++) {
      buildTruckBody(a.body.lods[l], l);
      a.body.lods[l].computeBounds();
    }
    buildWheelLODs(a.wheel, 0.50f, 0.30f);
    a.wheels = {
        {{-1.06f, 0.50f, 2.65f}, 0.50f, 0.30f, true},
        {{1.06f, 0.50f, 2.65f}, 0.50f, 0.30f, true},
        {{-1.06f, 0.50f, -1.65f}, 0.50f, 0.30f, false},
        {{1.06f, 0.50f, -1.65f}, 0.50f, 0.30f, false},
        {{-1.06f, 0.50f, -2.85f}, 0.50f, 0.30f, false},
        {{1.06f, 0.50f, -2.85f}, 0.50f, 0.30f, false},
    };
    a.collision = {{0, 1.65f, 0}, {1.21f, 1.65f, 3.90f}};
  }
}

const VehicleAsset& VehicleMeshLibrary::get(int model) const {
  if (model < 0 || model >= static_cast<int>(assets_.size())) return assets_[0];
  return assets_[model];
}

}  // namespace pp
