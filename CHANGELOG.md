# Changelog

All notable changes are listed here. The format follows [Keep a Changelog](https://keepachangelog.com/en/1.1.0/) and the project follows [Semantic Versioning](https://semver.org/) (until 1.0, a minor version may change the API).

## [Unreleased]

## [0.3.0] - 2026-12-15

### Changed
- Built on WorldWind Kotlin 2.2.0, Kotlin 2.5.0, Compose Multiplatform 1.13.0 and kotlinx.serialization 1.13.0. An Android app that uses `worldwind-compose` needs `compileSdk` 37.1 (`minorApiLevel = 1`).
- An image fill is laid on the polygon by the GPU instead of being cut to the shape beforehand: editing a picture polygon no longer makes the picture again, and it stays visible while a vertex is dragged (`ImageFit.Inscribed` is still cut beforehand).
- The selection highlight and the shape being edited are drawn apart from WWK's cached map textures, above the other shapes. The pulse is drawn at most 30 times a second.
- A shape with many points stays simplified for the camera while it is edited, and its handles are laid out again only when a drag ends.
- Vertex and "+" handles are round on every platform, and a selected marker is circled with a ring instead of framed by a square.
- A "+" handle is hidden while the camera is too far away for it to fit between the corners next to it.
- Shapes are no longer hashed vertex by vertex on every frame, and simplifying for a new zoom level is spread over several frames.
- A tap on a handle goes to the handle nearest to the finger, and only within `HandleStyle.tapSlack` of its dot; farther out in the grab area it is a tap on the ground under the finger, sent through the window's touch callback. A drag holds the handle nearest to where the finger first moves.
- `Morph`: colours are blended in OKLab. Outlines with no corners in common morph point to point (brought to the same number of points, turned the same way round and started where the points travel least) instead of crossfading; islands and holes are paired by place and size, and one that is only at one end grows from its centre or shrinks into it. A look that changes kind is laid over the old one with the two together as opaque as a straight blend; a shape that becomes another kind is whole by the half way point while the old one stays. The map no longer shows through half way. An outline that only appears or disappears fades.
- `Morph`: the frame is in the order of the second snapshot (the order the transition ends on), with what leaves beneath it, instead of the order of the first. Corners two outlines have in the very same place stay still even under other ids. A hatch's colours and a picture's background are no longer blended (each colour in between was a new texture on every frame): the two are laid over each other; a picture's place and size are blended. A picture fitted inside a moving outline is laid over from both ends instead of being made again for every frame.

### Added
- New `timeline` module (`worldwind-draw-timeline`): `TimelineStep`, steps that play in order or together (`groups`, `canJoin`, with a `StepClash` for steps that can't share a group), `Schedule` (when each group starts, `groupAt`, `totalMs`) and `Schedule.player`, an `Animatable` that plays a stretch of it, once or in a loop.
- `timeline`: camera flights. `CameraView` and `CameraMove` (both `@Serializable`), `flight` (van Wijk and Nuij's smooth zoom and pan, as Mapbox's `flyTo`), `cameraMove` (fly, dive from space, orbit, follow a moving point), `CameraFlight` and `FlightCamera`, `groundDistance`.
- `CameraOrbit` (wwk-adapter): turns and tilts the camera around the point it looks at.
- `CoordinateText` (core): reads a typed coordinate (decimal, degrees-minutes-seconds, UTM; English or Turkish direction letters) and converts UTM to WGS84 with Krüger's series.
- `Kmz` (serialization): reads the KML in a KMZ file on every platform, with its own unzip (stored and deflate).
- `Gpx` (serialization): reads GPX 1.0 and 1.1 tracks, routes and waypoints as lines and markers, optionally thinned with a tolerance in metres.
- `ShapeStyle.Hatch.opacity`: fades a hatch's lines and background together.
- `DrawLayer.onRenderablesChanged`: lets an app adjust what is drawn for changed shapes, before it is drawn.
- `DrawLayer.pixelScale`: the screen's density, for lines, outlines and markers equally big on every screen. A marker's `size` is in its units (density-independent pixels when it is the density), like a line's width; it was screen pixels.
- `TitleLayer` and `ShapeTitle`: titles on polygons and lines, at a polygon's visual centre (inside it even when it is not convex, in its fattest part, across the antimeridian too), half way along a line; left out on shapes too small on the screen and where they would overlap a bigger shape's.
- `WorldWindDrawEngine.addShapes` (`DrawEvent.AddShapes`): adds shapes made outside the engine, optionally in place of others, as one step that can be undone.
- `Setback.buildable` and `InsetEngine.inset` take a distance for each edge.
- `MarkerLabel.bold`.
- `DrawEvent.DeleteDraftPoint` and `DrawEvent.MoveDraftPoint`: remove or move one point of the shape being drawn, as one step that can be undone.
- `WorldWindDrawEngine.onDraftPointTapped`: tells the host which point of the shape being drawn was tapped.
- `HandleStyle.tapSlack`.
- `Antimeridian` (core): turning a shape about the globe's axis so that flat computations work on shapes across longitude ±180.
- `Morph.plan`: the work of a transition done once, then a frame for each `t` (`SnapshotTransition` uses it).
- `MorphOptions` for `Morph` and `SnapshotTransition`: shapes matched by name (`nameOf`) and by place (`byPlace`: a split parcel shows its pieces, polygons merge into the one they lie in), shapes at one end only that grow and shrink (`grow`), a cut that follows the neighbour moving into it (`difference`), and `HostDrawing` for what the host draws on shapes itself (a name, a symbol) to come and go with them.

### Fixed
- `Antimeridian.center` turned shapes that don't cross the antimeridian: lining up their parts left rounding noise (about 1e-15) that counted as a turn. `PolygonCenter.visualCenterOfRings` turned such a shape again and again until the stack overflowed (633 of the 11,187 Cliopatria shapes, such as the 1914 world map). The shift is now a whole number of turns, and `PolygonCenter` turns a shape only once.
- A line or an outline on the ground keeps its width on the screen as the camera zooms, and is as thick one way as the other, also on high ground.
- iOS: a second tap soon after the first was lost (taken for a double tap), and so was a tap where the finger slipped a little.
- Handles looked cut in half: their invisible touch areas hid what was drawn behind them. They are now drawn only for picking.
- A shape removed while it was being edited no longer crashes the app.
- A marker with a picture no longer shows as a white square for its first frames.
- A tap or a drag no longer writes the terrain's height into a vertex: positions from the map are on the ground (a line with a height was drawn as a 3D route and sank into hills).
- Web and iOS: a dragged vertex no longer jumps back when it is let go. The drag ends where the finger last moved (WWK 2.1.1 reports where the drag started).
- Web: a tap on the terrain where a point pick lists it as an object reaches `onTerrainPicked` (`canPickObjects` is false for a `Position`).
- The picture an image fill is drawn with under its polygon carries the polygon's `ENTITY_ID_KEY`, so a host that hides a shape's renderables hides it too.
- Shapes across the antimeridian (Russia, Fiji, the Aleutians as one shape): an image fill is drawn in two boxes either side of ±180 instead of across the whole globe, and a shape's parts, visual centre, merge, cut and inset are worked out on the shape as it is, not on a band round the world. `JtsOverlay.inset` no longer refuses such a shape.
- `ShareSplit` divides a plot that crosses the antimeridian: it is turned about the earth's axis, which keeps every area, divided and turned back. It used to refuse it.
- A polygon or line whose points on the antimeridian are given as 180 on one side and -180 on the other (as when the parts of a country cut there are joined) is no longer lost: WWK took the step from 180 to -180 for no crossing and drew nothing. Such a point now takes the side of the point before it.

## [0.2.0] - 2026-11-06

### Added
- **`measure`** (new module, `io.github.korugan32:worldwind-draw-measure`):
  - `Measure`: geodesic distance (Vincenty), length, perimeter and **area on the WGS84 ellipsoid** (a ball of the mean radius is out by 0.1% in Turkey and 0.4% at the equator), for a ring or for a polygon with holes and parts. `AreaUnit`: square metre, dönüm (1,000 m²), hectare, acre, square kilometre.
  - `ShareSplit`: divides a plot into shares of given areas ("a half and two quarters"): parallel cuts found by bisection on the true area, pieces cut by an `OverlayEngine` (so a plot that is not convex, or has holes or parts, is divided right); the shares agree with each other to ten millionths. The cuts run across the long way of the plot by default.
  - `Setback.buildable`: the part of a plot where a building may stand for a given setback distance (a hole grows by the same distance).
  - `Zoning`: taks (taban alanı katsayısı) and emsal (kaks) arithmetic, as a simulation.
- **`core`**: `InsetEngine` (a new interface that takes a strip of a given width off the inside of a polygon). `Wgs84` and `LocalFrame` are shared internals (`@InternalWorldWindDrawApi`).
- **`boolean-ops`**: `JtsOverlayEngine` is also an `InsetEngine` (`PolygonOverlay.inset`), done on a flat map in metres with mitred corners.

### Notes
- For exact shares give `ShareSplit` a `JtsOverlayEngine(gridSize = 0.0)`: the default rounds corners to 1e-7 degrees (about a centimetre).
- A plot that crosses the antimeridian (longitude 180) cannot be divided by `ShareSplit` (it works on longitude and latitude as a flat plane); `Setback` and `Measure` handle it.
- An id maker that keeps giving the same id now makes `inset` throw instead of looping for ever.
- No public API was removed.

## [0.1.0] - 2026-11-04

First release, on Maven Central as `io.github.korugan32:worldwind-draw-{core,adapter,serialization,boolean-ops,morph}:0.1.0`.

### Added
- **Drawing and editing** polygons (with holes and separate parts), polylines and markers on a WorldWind Kotlin globe: place points, drag corners, add a corner on an edge, move and resize markers; undo and redo that follow a drawing or editing session.
- **`WorldWindDrawEngine`**: one object that builds and connects the repository, history, state machine, map layer and touch input; `attachTo(window)` for Android, JVM, JS, Wasm and iOS.
- **Styling**: plain colours, hatch patterns, repeating images, images that fill a shape, outlines, marker labels, z-order.
- **Merge and cut** polygons (`boolean-ops`), simplify a shape.
- **Import and export**: JSON, GeoJSON, KML (`serialization`).
- **Morphing** between snapshots of a drawing (`morph`).
- **Effects**: `DrawOutline` (a polygon outline drawn by a neon pen, then the fill fades in) and `RouteMotion` (a vehicle along a route that arches into the air, with a trail and a shadow).
- `DrawnMarker.rotation`; an altitude above 0 on a line or a marker is that many metres above the ground.
- Platforms: Android (minSdk 29), iOS, web (`wasmJs`, and `js` without image fills), JVM.
- A closed public API (`explicitApi()`, `@InternalWorldWindDrawApi`) with an API dump checked on every build, and KDoc for all of it.

### Known limits
- Only tried on the iOS Simulator, not on a physical iPhone.
- No image fills on the `js` target; plain square edit handles on iOS and the web.
