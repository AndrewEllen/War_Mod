#if defined GBUFFERS_ENTITIES_TRANSLUCENT
    vec2 uv = texCoord;
    vec4 tint = glColor;
    vec3 position_scene = playerPos;
    vec3 sun_dir = mat3(gbufferModelViewInverse) * sunVec;
#elif defined PROGRAM_GBUFFERS_ENTITIES_TRANSLUCENT
    // Other translucent entities still use the normal Photon layer.
    warModLayer = vec4(0.0);
    warModRange = vec4(0.0);
#endif
#if defined PROGRAM_GBUFFERS_ENTITIES_TRANSLUCENT || defined GBUFFERS_ENTITIES_TRANSLUCENT
    if (uv.x > 7.98 && uv.x <= 61.01 && mod(uv.x+0.02,4.0) <= 1.04) {
        int tag = int(floor((uv.x + 0.25) / 4.0));
        float band = floor((uv.y+0.1)*0.5);
        vec2 p = 2.0 * (uv - vec2(float(tag)*4.0,2.0*band)) - 1.0;
        // Skip transparent corners before reading terrain and cloud depth.
        if ((tag == 2 || tag == 3) && dot(p,p) > 0.99) discard;
        vec3 physical = (position_scene - gbufferModelViewInverse[3].xyz) * exp2(band/64.0);
        float rangeToParticle = length(physical);
        vec3 ray = physical / max(0.001,rangeToParticle);
        float visibility = 1.0;
#ifdef WAR_MOD_COMPLEMENTARY
        ivec2 at = ivec2(gl_FragCoord.xy);
#if defined DISTANT_HORIZONS || defined VOXY
    #ifdef DISTANT_HORIZONS
        float lodZ = texelFetch(dhDepthTex, at, 0).x;
        vec4 lodView = dhProjectionInverse * (vec4(screenPos.xy, lodZ, 1.0) * 2.0 - 1.0);
    #else
        float lodZ = texelFetch(vxDepthTexTrans, at, 0).x;
        vec4 lodView = vxProjInv * (vec4(screenPos.xy, lodZ, 1.0) * 2.0 - 1.0);
    #endif
        if (lodZ > 0.0 && lodZ < 1.0) {
            float ground = length(lodView.xyz / lodView.w);
            float margin = clamp(ground * 0.014, 2.0, 30.0);
            visibility *= smoothstep(-margin, margin, ground - rangeToParticle);
        }
#endif
#if defined OVERWORLD && defined VL_CLOUDS_ACTIVE
        // Complementary stores the first cloud hit as sqrt(distance / range).
        float firstCloud = texelFetch(colortex5, at, 0).a;
        if (tag != 4 && firstCloud > 0.0 && firstCloud < 0.999) {
            float behind = rangeToParticle - firstCloud * firstCloud * renderDistance;
            visibility *= 1.0 - smoothstep(0.0, 12.0, behind);
        }
#endif
#elif defined LOD_MOD_ACTIVE
        // Compare against the distance of the real terrain and water, not the
        // compressed mesh. The two renderers use different projection matrices.
        ivec2 at = ivec2(gl_FragCoord.xy);
        float lodZ = min(texelFetch(lod_depth_tex_solid,at,0).x,texelFetch(lod_depth_tex,at,0).x);
        if (lodZ < 1.0) {
            float ground = length(screen_to_view_space(vec3(coord,lodZ),true,true));
            float margin = clamp(ground*0.014,2.0,30.0);
            visibility *= smoothstep(-margin,margin,ground-rangeToParticle);
        }
#endif
        if (visibility < 0.001) discard;
#if defined WORLD_OVERWORLD
        // A glow on the lens is screen-space. For everything in the world
        // compare the real fragment range against Photon's first cloud hit.
        if (tag != 4) {
            vec4 clouds = texelFetch(colortex18,ivec2(gl_FragCoord.xy),0);
            float behind = smoothstep(0.0, max(2.0,0.008*clouds.x),rangeToParticle-clouds.x);
            visibility *= mix(1.0, smoothstep(0.12,1.0,clouds.y),behind);
#if defined BLOCKY_CLOUDS && defined BLOCKY_CLOUDS_LAYER_2
            behind = smoothstep(0.0, max(2.0,0.008*clouds.z),rangeToParticle-clouds.z);
            visibility *= mix(1.0, smoothstep(0.12,1.0,clouds.w),behind);
#endif
            if (visibility < 0.001) discard;
        }
#endif
#ifdef WAR_MOD_COMPLEMENTARY
    #define warModNoise tex
#else
    #define warModNoise gtexture
#endif
        // WAR_MOD_PARTICLE
    #undef warModNoise
#ifdef WAR_MOD_COMPLEMENTARY
        // Complementary shades in display-like space before its own fog,
        // bloom and exposure. Preserve its auxiliary buffers on translucent quads.
        float haze = smoothstep(90.0, 2200.0, rangeToParticle);
        vec3 radiance = sqrt(max(c, vec3(0.0)));
        float emission = smoothstep(0.65, 1.2, max(radiance.r, radiance.b));
        radiance = mix(radiance, fogColor, 0.23 * haze * (1.0 - emission));
        gl_FragData[0] = vec4(radiance, a);
        gl_FragData[1] = vec4(0.0);
        gl_FragData[2] = vec4(0.0);
#if DETAIL_QUALITY > 0 || BLOCK_REFLECT_QUALITY >= 2 && RP_MODE >= 1 || WORLD_SPACE_REFLECTIONS > 0
        gl_FragData[3] = vec4(0.0);
#endif
#if DETAIL_QUALITY > 0 && (BLOCK_REFLECT_QUALITY >= 2 && RP_MODE >= 1 || WORLD_SPACE_REFLECTIONS > 0)
        gl_FragData[4] = vec4(0.0);
#endif
#else
        fragment_color = vec4(0.0);
        warModLayer = vec4(c*a,a);
        warModRange = vec4(min(rangeToParticle,8192.0)*a,0.0,0.0,a);
#endif
        return;
    }
#endif
