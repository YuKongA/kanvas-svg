package io.github.yukonga.kanvassvg

/**
 * Shared SkSL / AGSL runtime shader sources for GPU-accelerated SVG filter primitives and
 * exact 32-bit float `color-interpolation-filters="linearRGB"` evaluation.
 *
 * All shaders follow the subset accepted identically by Skia SkSL (Skiko) and Android AGSL (API 33+).
 * Inter-node inputs and outputs are premultiplied sRGB unless otherwise documented.
 */
internal object SvgFilterShaders {
    private const val COLOR_SPACE_HELPERS = """
        float srgbToLinear(float c) {
            if (c <= 0.04045) return c / 12.92;
            if (c >= 1.0) return 1.0;
            return pow((c + 0.055) / 1.055, 2.4);
        }
        float linearToSrgb(float c) {
            if (c <= 0.0031308) return c * 12.92;
            if (c >= 1.0) return 1.0;
            return clamp(1.055 * pow(c, 1.0 / 2.4) - 0.055, 0.0, 1.0);
        }
        float4 toLinearPremul(float4 p) {
            float a = clamp(p.a, 0.0, 1.0);
            if (a <= 0.0) return float4(0.0);
            float3 s = clamp(p.rgb / a, 0.0, 1.0);
            return float4(srgbToLinear(s.r) * a, srgbToLinear(s.g) * a, srgbToLinear(s.b) * a, a);
        }
        half4 fromLinearPremul(float4 lin) {
            float a = clamp(lin.a, 0.0, 1.0);
            if (a <= 0.0) return half4(0.0);
            float3 l = clamp(lin.rgb / a, 0.0, 1.0);
            float3 s = float3(linearToSrgb(l.r), linearToSrgb(l.g), linearToSrgb(l.b));
            return half4(s * a, a);
        }
    """

    const val SRGB_TO_LINEAR: String = """
        uniform shader src;
        $COLOR_SPACE_HELPERS
        half4 main(float2 coord) {
            return half4(toLinearPremul(float4(src.eval(coord))));
        }
    """

    const val LINEAR_TO_SRGB: String = """
        uniform shader src;
        $COLOR_SPACE_HELPERS
        half4 main(float2 coord) {
            return fromLinearPremul(float4(src.eval(coord)));
        }
    """

    const val LINEAR_COLOR_MATRIX: String = """
        uniform shader src;
        uniform float4 row0;
        uniform float4 row1;
        uniform float4 row2;
        uniform float4 row3;
        uniform float4 bias;
        $COLOR_SPACE_HELPERS
        half4 main(float2 coord) {
            float4 p = float4(src.eval(coord));
            float a = clamp(p.a, 0.0, 1.0);
            float3 s = a > 0.0 ? clamp(p.rgb / a, 0.0, 1.0) : float3(0.0);
            float4 lin = float4(srgbToLinear(s.r), srgbToLinear(s.g), srgbToLinear(s.b), a);
            float4 outLin = clamp(float4(
                dot(row0, lin) + bias.r,
                dot(row1, lin) + bias.g,
                dot(row2, lin) + bias.b,
                dot(row3, lin) + bias.a
            ), 0.0, 1.0);
            float3 outSrgb = float3(
                linearToSrgb(outLin.r),
                linearToSrgb(outLin.g),
                linearToSrgb(outLin.b)
            );
            return half4(outSrgb * outLin.a, outLin.a);
        }
    """

    const val SRGB_ARITHMETIC: String = """
        uniform shader first;
        uniform shader second;
        uniform float4 k;
        half4 main(float2 coord) {
            float4 p = float4(first.eval(coord));
            float4 q = float4(second.eval(coord));
            float4 r = clamp(k.x * p * q + k.y * p + k.z * q + float4(k.w), 0.0, 1.0);
            float a = r.a;
            return half4(min(r.rgb, float3(a)), a);
        }
    """

    const val LINEAR_ARITHMETIC: String = """
        uniform shader first;
        uniform shader second;
        uniform float4 k;
        $COLOR_SPACE_HELPERS
        half4 main(float2 coord) {
            float4 p = toLinearPremul(float4(first.eval(coord)));
            float4 q = toLinearPremul(float4(second.eval(coord)));
            float4 r = clamp(k.x * p * q + k.y * p + k.z * q + float4(k.w), 0.0, 1.0);
            return fromLinearPremul(r);
        }
    """

    // mode: 0=over, 1=in, 2=out, 3=atop, 4=xor, 5=lighter
    const val LINEAR_COMPOSITE: String = """
        uniform shader first;
        uniform shader second;
        uniform float mode;
        $COLOR_SPACE_HELPERS
        half4 main(float2 coord) {
            float4 p = toLinearPremul(float4(first.eval(coord)));
            float4 q = toLinearPremul(float4(second.eval(coord)));
            float4 r;
            if (mode < 0.5) {
                r = p + q * (1.0 - p.a);
            } else if (mode < 1.5) {
                r = p * q.a;
            } else if (mode < 2.5) {
                r = p * (1.0 - q.a);
            } else if (mode < 3.5) {
                r = p * q.a + q * (1.0 - p.a);
            } else if (mode < 4.5) {
                r = p * (1.0 - q.a) + q * (1.0 - p.a);
            } else {
                r = p + q;
            }
            return fromLinearPremul(clamp(r, 0.0, 1.0));
        }
    """

    const val LINEAR_DROP_SHADOW: String = """
        uniform shader src;
        uniform shader shadowMask;
        uniform float4 floodLinear;
        $COLOR_SPACE_HELPERS
        half4 main(float2 coord) {
            float4 fg = toLinearPremul(float4(src.eval(coord)));
            float maskA = clamp(float(shadowMask.eval(coord).a), 0.0, 1.0);
            float4 shadow = floodLinear * maskA;
            float4 outLin = clamp(fg + shadow * (1.0 - fg.a), 0.0, 1.0);
            return fromLinearPremul(outLin);
        }
    """

    const val COMPONENT_TRANSFER_LUT: String = """
        uniform shader src;
        uniform shader lut;
        uniform float linearSpace;
        uniform float lutMax;
        $COLOR_SPACE_HELPERS
        float lookup16(float value, float row) {
            float pos = clamp(value, 0.0, 1.0) * lutMax;
            float i0 = floor(pos);
            float i1 = min(i0 + 1.0, lutMax);
            float frac = pos - i0;
            float4 p0 = float4(lut.eval(float2(i0 + 0.5, row + 0.5)));
            float4 p1 = float4(lut.eval(float2(i1 + 0.5, row + 0.5)));
            float v0 = (floor(p0.r * 255.0 + 0.5) * 256.0 + floor(p0.g * 255.0 + 0.5)) / 65535.0;
            float v1 = (floor(p1.r * 255.0 + 0.5) * 256.0 + floor(p1.g * 255.0 + 0.5)) / 65535.0;
            return v0 + (v1 - v0) * frac;
        }
        half4 main(float2 coord) {
            float4 p = float4(src.eval(coord));
            float a = clamp(p.a, 0.0, 1.0);
            float3 s = a > 0.0 ? clamp(p.rgb / a, 0.0, 1.0) : float3(0.0);
            float3 c = linearSpace > 0.5
                ? float3(srgbToLinear(s.r), srgbToLinear(s.g), srgbToLinear(s.b))
                : s;
            float outR = lookup16(c.r, 0.0);
            float outG = lookup16(c.g, 1.0);
            float outB = lookup16(c.b, 2.0);
            float outA = lookup16(a, 3.0);
            float3 outSrgb = linearSpace > 0.5
                ? float3(linearToSrgb(outR), linearToSrgb(outG), linearToSrgb(outB))
                : float3(outR, outG, outB);
            return half4(outSrgb * outA, outA);
        }
    """

    const val TURBULENCE: String = """
        uniform shader lut;
        uniform float2 coordOffset;
        uniform float2 coordScale;
        uniform float2 noiseScale;
        uniform float2 origin;
        uniform float2 period;
        uniform float2 wrap;
        uniform float4 flags; // x=octaves, y=fractal(0/1), z=linearSpace(0/1), w=unused
        $COLOR_SPACE_HELPERS
        float latticeIdx(float cell, float per, float wrapVal) {
            float w = cell;
            if (per > 0.5 && cell >= wrapVal) {
                w = wrapVal - per + mod(cell - wrapVal, per);
            }
            return mod(w, 256.0);
        }
        float latticeAt(float idx) {
            float4 p = float4(lut.eval(float2(idx + 0.5, 0.5)));
            return floor(p.r * 255.0 + 0.5);
        }
        float gradAt(float idx, float row) {
            float4 p = float4(lut.eval(float2(idx + 0.5, row + 0.5)));
            float q = floor(p.r * 255.0 + 0.5) * 256.0 + floor(p.g * 255.0 + 0.5);
            return (q / 65535.0) * 2.0 - 1.0;
        }
        float channelNoise(float rowX, float rowY, float tl, float tr, float bl, float br, float rx, float ry, float sx, float sy) {
            float a = rx * gradAt(tl, rowX) + ry * gradAt(tl, rowY);
            float b = (rx - 1.0) * gradAt(tr, rowX) + ry * gradAt(tr, rowY);
            float c = rx * gradAt(bl, rowX) + (ry - 1.0) * gradAt(bl, rowY);
            float d = (rx - 1.0) * gradAt(br, rowX) + (ry - 1.0) * gradAt(br, rowY);
            float top = a + sx * (b - a);
            float bot = c + sx * (d - c);
            return top + sy * (bot - top);
        }
        half4 main(float2 coord) {
            float2 px = (coord - coordOffset) * coordScale;
            float2 p = (px - origin) * noiseScale;
            if (period.x < 0.5) p.x = mod(p.x, 256.0);
            if (period.y < 0.5) p.y = mod(p.y, 256.0);
            float2 per = period;
            float2 wr = wrap;
            float weight = 1.0;
            float4 sums = float4(0.0);
            float octaves = flags.x;
            float fractal = flags.y;
            for (int o = 0; o < 16; o++) {
                if (float(o) >= octaves) break;
                float fx = floor(p.x);
                float fy = floor(p.y);
                float rx = p.x - fx;
                float ry = p.y - fy;
                float ix0 = latticeAt(latticeIdx(fx, per.x, wr.x));
                float ix1 = latticeAt(latticeIdx(fx + 1.0, per.x, wr.x));
                float iy0 = latticeIdx(fy, per.y, wr.y);
                float iy1 = latticeIdx(fy + 1.0, per.y, wr.y);
                float tl = latticeAt(mod(ix0 + iy0, 256.0));
                float tr = latticeAt(mod(ix1 + iy0, 256.0));
                float bl = latticeAt(mod(ix0 + iy1, 256.0));
                float br = latticeAt(mod(ix1 + iy1, 256.0));
                float sx = rx * rx * (3.0 - 2.0 * rx);
                float sy = ry * ry * (3.0 - 2.0 * ry);
                float n0 = channelNoise(1.0, 2.0, tl, tr, bl, br, rx, ry, sx, sy);
                float n1 = channelNoise(3.0, 4.0, tl, tr, bl, br, rx, ry, sx, sy);
                float n2 = channelNoise(5.0, 6.0, tl, tr, bl, br, rx, ry, sx, sy);
                float n3 = channelNoise(7.0, 8.0, tl, tr, bl, br, rx, ry, sx, sy);
                float4 v = float4(n0, n1, n2, n3);
                sums += weight * (fractal > 0.5 ? v : abs(v));
                p *= 2.0;
                if (per.x < 0.5) p.x = mod(p.x, 256.0);
                if (per.y < 0.5) p.y = mod(p.y, 256.0);
                per *= 2.0;
                wr *= 2.0;
                weight *= 0.5;
            }
            float4 c = fractal > 0.5 ? clamp(0.5 + 0.5 * sums, 0.0, 1.0) : clamp(sums, 0.0, 1.0);
            float3 rgb = flags.z > 0.5
                ? float3(linearToSrgb(c.r), linearToSrgb(c.g), linearToSrgb(c.b))
                : c.rgb;
            return half4(rgb * c.a, c.a);
        }
    """

    const val DISPLACEMENT_MAP: String = """
        uniform shader src;
        uniform shader map;
        uniform float2 dispScale;
        uniform float4 flags; // x=xChannel(0..3), y=yChannel(0..3), z=linearSpace(0/1), w=unused
        $COLOR_SPACE_HELPERS
        float pickChannel(float4 straight, float ch) {
            if (ch < 0.5) return straight.r;
            if (ch < 1.5) return straight.g;
            if (ch < 2.5) return straight.b;
            return straight.a;
        }
        half4 main(float2 coord) {
            float4 m = float4(map.eval(coord));
            float a = clamp(m.a, 0.0, 1.0);
            float3 s = a > 0.0 ? clamp(m.rgb / a, 0.0, 1.0) : float3(0.0);
            float3 rgb = flags.z > 0.5
                ? float3(srgbToLinear(s.r), srgbToLinear(s.g), srgbToLinear(s.b))
                : s;
            float4 straight = float4(rgb, a);
            float cx = pickChannel(straight, flags.x);
            float cy = pickChannel(straight, flags.y);
            float2 target = coord + float2(dispScale.x * (cx - 0.5), dispScale.y * (cy - 0.5));
            return src.eval(target);
        }
    """

    const val CONVOLVE_MATRIX: String = """
        uniform shader src;
        uniform float4 bounds; // left, top, right, bottom in coord space
        uniform float4 params; // x=orderX, y=orderY, z=targetX, w=targetY
        uniform float4 stepAndEdge; // x=dx, y=dy, z=edgeMode(0=none,1=dup,2=wrap), w=bias
        uniform float4 flags; // x=preserveAlpha(0/1), y=linearSpace(0/1), z=invScaleX, w=invScaleY
        uniform float4 row0;
        uniform float4 row1;
        uniform float4 row2;
        uniform float4 row3;
        uniform float4 row4;
        uniform float4 col4;
        uniform float w44;
        $COLOR_SPACE_HELPERS
        float weightAt(int x, int y) {
            if (x == 4) {
                if (y == 0) return col4.x;
                if (y == 1) return col4.y;
                if (y == 2) return col4.z;
                if (y == 3) return col4.w;
                return w44;
            }
            float4 r = y == 0 ? row0 : (y == 1 ? row1 : (y == 2 ? row2 : (y == 3 ? row3 : row4)));
            if (x == 0) return r.x;
            if (x == 1) return r.y;
            if (x == 2) return r.z;
            return r.w;
        }
        float extendCoord(float v, float lo, float hi, float halfStep, float mode) {
            if (mode > 1.5) {
                float sz = hi - lo;
                return lo + mod(v - lo, sz);
            }
            if (mode > 0.5) {
                return clamp(v, lo + halfStep, hi - halfStep);
            }
            return v;
        }
        half4 main(float2 coord) {
            float orderX = params.x;
            float orderY = params.y;
            float targetX = params.z;
            float targetY = params.w;
            float edgeMode = stepAndEdge.z;
            float bias = stepAndEdge.w;
            float preserveAlpha = flags.x;
            float linearSpace = flags.y;
            float halfX = 0.5 * flags.z;
            float halfY = 0.5 * flags.w;
            float4 acc = float4(0.0);
            for (int ky = 0; ky < 5; ky++) {
                if (float(ky) >= orderY) break;
                float sy = extendCoord(coord.y + (float(ky) - targetY) * stepAndEdge.y, bounds.y, bounds.w, halfY, edgeMode);
                for (int kx = 0; kx < 5; kx++) {
                    if (float(kx) >= orderX) break;
                    float w = weightAt(kx, ky);
                    if (w == 0.0) continue;
                    float sx = extendCoord(coord.x + (float(kx) - targetX) * stepAndEdge.x, bounds.x, bounds.z, halfX, edgeMode);
                    float4 samplePx = float4(0.0);
                    if (edgeMode > 0.5 || (sx >= bounds.x && sx < bounds.z && sy >= bounds.y && sy < bounds.w)) {
                        samplePx = float4(src.eval(float2(sx, sy)));
                    }
                    if (preserveAlpha > 0.5) {
                        float sa = clamp(samplePx.a, 0.0, 1.0);
                        float3 st = sa > 0.0 ? clamp(samplePx.rgb / sa, 0.0, 1.0) : float3(0.0);
                        if (linearSpace > 0.5) {
                            st = float3(srgbToLinear(st.r), srgbToLinear(st.g), srgbToLinear(st.b));
                        }
                        acc.rgb += st * w;
                    } else {
                        float4 sp = linearSpace > 0.5 ? toLinearPremul(samplePx) : samplePx;
                        acc += sp * w;
                    }
                }
            }
            if (preserveAlpha > 0.5) {
                float origA = clamp(float(src.eval(coord).a), 0.0, 1.0);
                float3 outRgb = clamp(acc.rgb + float3(bias), 0.0, 1.0);
                if (linearSpace > 0.5) {
                    outRgb = float3(linearToSrgb(outRgb.r), linearToSrgb(outRgb.g), linearToSrgb(outRgb.b));
                }
                return half4(outRgb * origA, origA);
            } else {
                float outA = clamp(acc.a + bias, 0.0, 1.0);
                float3 outPremul = min(float3(outA), clamp(acc.rgb + float3(bias * outA), 0.0, 1.0));
                if (linearSpace > 0.5) {
                    return fromLinearPremul(float4(outPremul, outA));
                }
                return half4(outPremul, outA);
            }
        }
    """

    const val LIGHTING: String = """
        uniform shader src;
        uniform float4 boundsPx; // left, top, right, bottom in device pixels
        uniform float2 coordOffset;
        uniform float2 coordScale;
        uniform float2 invCoordScale;
        uniform float4 modeParams; // x=specular(0/1), y=lightType(0=dist,1=pt,2=spot), z=linearSpace(0/1), w=surfaceScale
        uniform float4 lightParams; // x=intensity, y=exponent, z=spotCutoff, w=spotExponent
        uniform float4 lightColor; // rgb=color in primitive space, a=unused
        uniform float4 stepAndSurf; // x=dxPx, y=dyPx, z=surfaceScaleX, w=surfaceScaleY
        uniform float4 originAndUnused; // x=originX, y=originY
        uniform float4 lightPos; // xyz=light direction(distant) or pos(point/spot)
        uniform float4 spotAxis; // xyz=normalized spot axis (0 if degenerate)
        $COLOR_SPACE_HELPERS
        float alphaAt(float2 c) {
            return clamp(float(src.eval(c).a), 0.0, 1.0);
        }
        half4 main(float2 coord) {
            float2 px = (coord - coordOffset) * coordScale;
            float dx = stepAndSurf.x;
            float dy = stepAndSurf.y;
            float2 stepC = float2(dx * invCoordScale.x, dy * invCoordScale.y);
            float center = alphaAt(coord);
            float hasL = px.x - dx >= boundsPx.x + 0.499 ? 1.0 : 0.0;
            float hasR = px.x + dx <= boundsPx.z - 0.499 ? 1.0 : 0.0;
            float hasT = px.y - dy >= boundsPx.y + 0.499 ? 1.0 : 0.0;
            float hasB = px.y + dy <= boundsPx.w - 0.499 ? 1.0 : 0.0;
            float l = hasL > 0.5 ? alphaAt(coord + float2(-stepC.x, 0.0)) : center;
            float r = hasR > 0.5 ? alphaAt(coord + float2(stepC.x, 0.0)) : center;
            float t = hasT > 0.5 ? alphaAt(coord + float2(0.0, -stepC.y)) : center;
            float b = hasB > 0.5 ? alphaAt(coord + float2(0.0, stepC.y)) : center;
            float tl = (hasT > 0.5 && hasL > 0.5) ? alphaAt(coord + float2(-stepC.x, -stepC.y)) : (hasT > 0.5 ? t : l);
            float tr = (hasT > 0.5 && hasR > 0.5) ? alphaAt(coord + float2(stepC.x, -stepC.y)) : (hasT > 0.5 ? t : r);
            float bl = (hasB > 0.5 && hasL > 0.5) ? alphaAt(coord + float2(-stepC.x, stepC.y)) : (hasB > 0.5 ? b : l);
            float br = (hasB > 0.5 && hasR > 0.5) ? alphaAt(coord + float2(stepC.x, stepC.y)) : (hasB > 0.5 ? b : r);
            float xCount = hasL + hasR;
            float yCount = hasT + hasB;
            float gradX = 2.0 * (r - l) + hasT * (tr - tl) + hasB * (br - bl);
            float gradY = 2.0 * (b - t) + hasL * (bl - tl) + hasR * (br - tr);
            float h = modeParams.w;
            float nx = xCount < 0.5 ? 0.0 : -2.0 * h * gradX / ((dx / stepAndSurf.z) * xCount * (2.0 + yCount));
            float ny = yCount < 0.5 ? 0.0 : -2.0 * h * gradY / ((dy / stepAndSurf.w) * yCount * (2.0 + xCount));
            float lightType = modeParams.y;
            float3 lv;
            float lightLen;
            if (lightType < 0.5) {
                lv = lightPos.xyz;
                lightLen = 1.0;
            } else {
                lv = float3(
                    lightPos.x - (px.x - originAndUnused.x) / stepAndSurf.z,
                    lightPos.y - (px.y - originAndUnused.y) / stepAndSurf.w,
                    lightPos.z - h * center
                );
                lightLen = length(lv);
            }
            float specular = modeParams.x;
            if (lightLen <= 0.0) {
                return specular > 0.5 ? half4(0.0) : half4(0.0, 0.0, 0.0, 1.0);
            }
            float attenuation = 1.0;
            if (lightType > 1.5) {
                float axisLen = length(spotAxis.xyz);
                float cosine = axisLen > 0.0 ? -dot(lv, spotAxis.xyz) / (axisLen * lightLen) : 0.0;
                if (cosine <= 0.0 || cosine < lightParams.z) {
                    attenuation = 0.0;
                } else {
                    attenuation = pow(min(cosine, 1.0), lightParams.w);
                }
            }
            float hz = specular > 0.5 ? lv.z + lightLen : lv.z;
            float vecLen = specular > 0.5 ? length(float3(lv.x, lv.y, hz)) : lightLen;
            float nLen = length(float3(nx, ny, 1.0));
            float ndotl = vecLen > 0.0 ? clamp((nx * lv.x + ny * lv.y + hz) / (nLen * vecLen), 0.0, 1.0) : 0.0;
            float gain = (lightParams.x <= 0.0 || ndotl <= 0.0)
                ? 0.0
                : lightParams.x * attenuation * (lightParams.y == 1.0 ? ndotl : pow(ndotl, lightParams.y));
            float3 lit = gain * lightColor.rgb;
            float a = specular > 0.5 ? clamp(max(lit.r, max(lit.g, lit.b)), 0.0, 1.0) : 1.0;
            float3 premul = min(float3(a), clamp(lit, 0.0, 1.0));
            if (modeParams.z > 0.5) {
                return fromLinearPremul(float4(premul, a));
            }
            return half4(premul, a);
        }
    """

    const val TILE: String = """
        uniform shader src;
        uniform float4 tileRect; // x=left, y=top, z=width, w=height
        half4 main(float2 coord) {
            float2 wrapped = tileRect.xy + mod(coord - tileRect.xy, tileRect.zw);
            return src.eval(wrapped);
        }
    """

    const val MORPHOLOGY_1D: String = """
        uniform shader src;
        uniform float4 bounds; // left, top, right, bottom
        uniform float4 params; // x=stepX, y=stepY, z=radius(int 1..32), w=dilate(0/1)
        half4 main(float2 coord) {
            float radius = params.z;
            float dilate = params.w;
            float4 acc = dilate > 0.5 ? float4(0.0) : float4(1.0);
            for (int i = -32; i <= 32; i++) {
                float fi = float(i);
                if (fi < -radius || fi > radius) continue;
                float2 p = coord + float2(fi * params.x, fi * params.y);
                float4 s = (p.x >= bounds.x && p.x < bounds.z && p.y >= bounds.y && p.y < bounds.w)
                    ? float4(src.eval(p))
                    : float4(0.0);
                acc = dilate > 0.5 ? max(acc, s) : min(acc, s);
            }
            return half4(acc);
        }
    """
}
