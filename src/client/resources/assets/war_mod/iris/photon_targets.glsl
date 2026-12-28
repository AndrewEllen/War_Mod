const int colortex19Format = R16F;
const bool colortex19Clear = true;
const vec4 colortex19ClearColor = vec4(0.0, 0.0, 0.0, 0.0);
const int colortex17Format = RGBA16F;
const bool colortex17Clear = true;
#ifdef BLOCKY_CLOUDS_LAYER_2
const int colortex18Format = RGBA16F;
#else
const int colortex18Format = RG16F;
#endif
const bool colortex18Clear = false;
const vec4 colortex17ClearColor = vec4(0.0, 0.0, 0.0, 0.0);
