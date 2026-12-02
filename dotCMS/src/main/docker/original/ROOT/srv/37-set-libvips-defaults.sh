#!/bin/bash

## Keeps libvips off Highway's SVE targets unless the container says otherwise.
##
## libvips is built against Ubuntu's Highway 1.0.7, which makes it compile a fallback
## in shrinkv_hwy.cpp that assumes 128-bit SVE vectors. On 256-bit SVE CPUs (AWS
## Graviton3) that path adds neighbouring pixel sums twice, so every resize that
## shrinks by 4x or more comes out with false colours. CPUs without SVE (Graviton2,
## x86) are unaffected.
##
## VIPS_VECTOR is the bitmask of Highway targets libvips disables at startup. The
## default below sets Highway 1.0.7's SVE2_128, SVE_256, SVE2 and SVE bits (1<<24 to
## 1<<27), so SVE CPUs fall back to NEON. The bits name no x86 target.
##
## Only applied when none of VIPS_VECTOR, VIPS_NOVECTOR or the older IM_NOVECTOR is
## set: libvips ignores the NOVECTOR switches whenever VIPS_VECTOR is present, so a
## default here would silently break a container that turns SIMD off with them.
## Setting VIPS_VECTOR=0 re-enables every target.
##
## Drop this once libvips is built against Highway 1.1.0 or later.

DEFAULT_VIPS_VECTOR=251658240

if [[ -z "${VIPS_VECTOR+x}" && -z "${VIPS_NOVECTOR+x}" && -z "${IM_NOVECTOR+x}" ]]; then
  export VIPS_VECTOR="$DEFAULT_VIPS_VECTOR"
fi
