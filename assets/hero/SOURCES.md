# Hero artwork — sources, licensing and production

The home-screen hero is a single locally bundled composite artwork,
`hero_artwork.jpg` (1600×833, ~375 KiB JPEG, quality 84), declared in
`pubspec.yaml`. No image is loaded from the network at runtime — the app
remains fully offline. The composite was produced for the Phase 1 final
visual refinement by professionally compositing three licensed
photographs (rather than placing live widgets over a backdrop, which read
as pasted-together stock at device size):

- **Backdrop** — misty river and forest valley. Photograph by
  Steve Carter via Unsplash/Picsum (`id/1044`,
  https://unsplash.com/photos/Ixp4YhCKZkI). Graded down (brightness,
  saturation) and finished with charcoal scrims at the top, bottom and
  side edges so the panel integrates with the charcoal app background
  and the framed photos sit with natural depth.
- **Main framed photo (front right)** — Yosemite valley floor, river
  reflection and granite (the large overlapping print). Photograph by
  Christian Joudrey via Unsplash/Picsum (`id/1043`,
  https://unsplash.com/photos/mWRR1xj95hg).
- **Secondary framed photo (behind left)** — snow-covered peaks.
  Photograph by Go Wild via Unsplash/Picsum (`id/29`,
  https://unsplash.com/photos/V0yAek6BgGk).

Production (Pillow): each print was given a thin warm off-white frame
with a subtle vertical tone gradient, hairline edge highlight and inner
contact shadow; prints were rotated a few degrees in opposite senses
(−2.5° main, +4° secondary) with two-layer soft drop shadows (broad +
contact) so the overlap reads as physical prints with believable depth.
All three photographs received a shared gentle grade (contrast ~1.04,
saturation 0.84–0.95, slight warm balance) so colours sit together
instead of clashing. A subtle diagonal sheen was added to the main
print only. The emerald recovery badge was drawn in the same pass
(supersampled): charcoal separator ring, emerald gradient disc with a
soft top-left highlight, and a near-black-green circular recovery arrow
with an integrated arrowhead, positioned straddling the main frame's
lower-right corner. The composite was resized to 1600×833 and saved as
an optimised JPEG.

Unsplash photographs are free to use under the Unsplash License
(https://unsplash.com/license) — commercial use permitted, no
attribution required (recorded here for provenance). No user photos are
used anywhere. The previous loose hero files (`hero_main.jpg`,
`photo_left.jpg`, `photo_right.jpg`) were replaced by this composite in
the final visual refinement and are no longer bundled.
