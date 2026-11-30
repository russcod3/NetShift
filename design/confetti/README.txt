Completion confetti reference and native adaptation
=================================================

Source: https://www.figma.com/design/k73lIwiJuXYlwX5hZe42zV/NetShift?node-id=8-13039
Selection: Riff 23 Confetti Burst, original 1080 x 1920 scene and 7-second timeline.

Original evidence
- figma-design.tsx preserves the exported layout with local SVG paths.
- figma-motion.json preserves the authoritative CSS keyframes from get_motion_context.
- svg/ contains all 36 original SVG assets. These sources are not modified or loaded over the network at runtime.

Native implementation
- CompletionBurstMotion.kt samples the exact exported positions, rotations, scale-Y flutter, opacity, cubic curves and path trims.
- CompletionBurst.kt draws the 100 original confetti pieces, disc, shine, check, flash and three shock rings with native Compose.
- The artwork uses the reference scene's common coordinate system, scaled uniformly around its center and cropped into the popup illustration. A feathered edge blends the illustration into the existing dialog.
- The popup starts at the burst cue (1,300 ms), plays once to 7,000 ms and holds the disc/check/ring at 5,200 ms so the reference demo's reset does not undo the success state. All burst keyframe values and relative timings are preserved.
- Playback respects the existing system-animation preference. Disabled animations show a static success check without particles, flash or shock rings.
- Artwork is preloaded during the network test and cached with application context. Okay can dismiss the popup during playback.
- No new Android runtime dependency is added.

Rebuilding the artwork and motion data
1. From the repository root, install the build-only renderer:
   npm install --prefix build/confetti-tools --no-save --package-lock=false @resvg/resvg-js@2.6.2
2. Run node design/confetti/extract-motion.cjs
3. Run node design/confetti/prepare-assets.cjs

The asset converter only removes the opacity baked into assets exported at an invisible initial state and restores their fallback 32px SVG viewport to the inspected Figma ellipse bounds. Original circle/path geometry, gradients and strokes are preserved. Check and ring path masks come directly from their SVG path data. The output is 36 local PNG sprites plus resource metadata; all originals remain in svg/ for review.

Verification targets
- Four JVM checks cover inventory, exact particle samples, easing/overshoot and the held success state.
- The emulator captures burst start, flight, settled success and reduced motion in build/ui-review.
- The motion UI check compares rendered frames to establish movement, one-shot settling and a static reduced-motion result, and dismisses the dialog during the burst.
- The existing test-screen flow checks completion notification, retained meter and Test again with mobile-data confirmation.
