/*
 * UCUCraft Weather: animated weather layers for Dynmap.
 *   Wind            colour field by speed with tapered streamlines drifting downwind
 *   Fog clouds      drifting cloud banks where fog passes the plugin's fog threshold
 *   Cyclones        rotating spiral cloud bands, eye and eyewall, track and forecast cone
 *   Event effects   one animation per event (eruption, tsunami, quake, aurora, eclipse ...)
 * Installed by the UcucraftWeather plugin into Dynmap's web/js folder. Enable it with
 *   - class: org.dynmap.ClientComponent
 *     type: ucucraftweather
 * under components in plugins/dynmap/configuration.txt. Optional keys: show-wind, show-fog,
 * show-cyclones, show-events (layers on at load), refresh (seconds), opacity (wind colour 0..1),
 * fog-opacity, particles (streamline density multiplier).
 * Data comes from ucucraft/weather_<world>.json, written by the plugin every few seconds.
 */
componentconstructors['ucucraftweather'] = function(dynmap, configuration) {
	var map = dynmap.map;
	function flag(name, fallback) {
		var v = configuration[name];
		return v === undefined ? fallback : (v === true || v === 'true');
	}
	function number(name, fallback) {
		var v = Number(configuration[name]);
		return configuration[name] === undefined || isNaN(v) ? fallback : v;
	}
	var refresh = Math.max(5, number('refresh', 15)) * 1000;
	var windOpacity = number('opacity', 0.55), fogOpacity = number('fog-opacity', 0.85);
	var density = number('particles', 1);
	var STALE = 10 * 60 * 1000;
	var DPR = Math.min(2, window.devicePixelRatio || 1);

	function clamp(v, a, b) { return v < a ? a : v > b ? b : v; }
	function smooth(a, b, v) { var t = clamp((v - a) / (b - a), 0, 1); return t * t * (3 - 2 * t); }

	// ---------------------------------------------------------------- data

	var data = null;

	function bytes(b64) {
		var raw = atob(b64), out = new Uint8Array(raw.length);
		for (var i = 0; i < raw.length; i++) out[i] = raw.charCodeAt(i);
		return out;
	}

	function hex(c) {
		var v = parseInt(String(c).replace('#', ''), 16);
		return [(v >> 16) & 255, (v >> 8) & 255, v & 255];
	}

	function fileName(world) {
		return 'weather_' + String(world).replace(/[^A-Za-z0-9_.-]/g, '_') + '.json';
	}

	function decode(d) {
		var n = d.nx * d.nz, u = bytes(d.u), v = bytes(d.v), f = bytes(d.fog);
		d.U = new Float32Array(n);
		d.V = new Float32Array(n);
		d.F = new Float32Array(n);
		d.maxFog = 0;
		for (var i = 0; i < n; i++) {
			d.U[i] = ((u[i] << 24) >> 24) / d.scale;
			d.V[i] = ((v[i] << 24) >> 24) / d.scale;
			d.F[i] = f[i] / 255;
			if (d.F[i] > d.maxFog) d.maxFog = d.F[i];
		}
		d.K = bytes(d.kind);
		d.colors = d.kinds.map(function(kind) { return hex(kind[1]); });
		d.x1 = d.x0 + d.nx * d.step;
		d.z1 = d.z0 + d.nz * d.step;
		d.cyclones = d.cyclones || [];
		d.events = d.events || [];
		d.timescale = d.timescale === undefined ? 1 : d.timescale;
		d.fogThreshold = d.fogThreshold === undefined ? 0.45 : d.fogThreshold;
		d.loadedAt = Date.now();
		// Seconds the file had aged when it arrived; clock skew is bounded.
		d.lag = clamp((d.loadedAt - d.time) / 1000, 0, 30);
		return d;
	}

	/** Seconds since the plugin sampled the data. */
	function elapsed() {
		return data ? (Date.now() - data.loadedAt) / 1000 + data.lag : 0;
	}

	/** The season under the theme's title badge; the bare name when the data is old. */
	function season(d) {
		var sub = document.querySelector('.uc-brand .uc-sub');
		if (!sub || !sub.dataset.name) return;
		sub.textContent = sub.dataset.name + (d && d.season && Date.now() - d.time < STALE ? ' · ' + d.season : '');
	}

	function load() {
		var world = dynmap.world && dynmap.world.name;
		if (!world) return;
		$.ajax({ url: 'ucucraft/' + fileName(world), dataType: 'json', cache: false })
			.done(function(d) {
				if (!dynmap.world || dynmap.world.name !== world) return;
				season(d);
				data = (d && d.world === world && Date.now() - d.time < STALE) ? decode(d) : null;
				refreshStatic(false);
			})
			.fail(function() {
				if (dynmap.world && dynmap.world.name === world) { data = null; refreshStatic(false); }
			});
	}

	/** Bilinear sample at a block position, or null outside the data. out = [u, v, fog, kind, r, g, b]. */
	function sample(x, z, out) {
		var d = data;
		if (!d || x < d.x0 || z < d.z0 || x >= d.x1 || z >= d.z1) return null;
		var gx = (x - d.x0) / d.step - 0.5, gz = (z - d.z0) / d.step - 0.5;
		var i0 = clamp(Math.floor(gx), 0, d.nx - 1), k0 = clamp(Math.floor(gz), 0, d.nz - 1);
		var i1 = Math.min(d.nx - 1, i0 + 1), k1 = Math.min(d.nz - 1, k0 + 1);
		var tx = clamp(gx - i0, 0, 1), tz = clamp(gz - k0, 0, 1);
		var a = k0 * d.nx + i0, b = k0 * d.nx + i1, c = k1 * d.nx + i0, e = k1 * d.nx + i1;
		var w0 = (1 - tx) * (1 - tz), w1 = tx * (1 - tz), w2 = (1 - tx) * tz, w3 = tx * tz;
		out[0] = d.U[a] * w0 + d.U[b] * w1 + d.U[c] * w2 + d.U[e] * w3;
		out[1] = d.V[a] * w0 + d.V[b] * w1 + d.V[c] * w2 + d.V[e] * w3;
		out[2] = d.F[a] * w0 + d.F[b] * w1 + d.F[c] * w2 + d.F[e] * w3;
		if (out.length > 3) {
			// Fog colour: the corners' profile colours weighted by their fog, so kinds blend at their edges.
			var f0 = w0 * d.F[a], f1 = w1 * d.F[b], f2 = w2 * d.F[c], f3 = w3 * d.F[e], sum = f0 + f1 + f2 + f3;
			var best = a, top = f0;
			if (f1 > top) { top = f1; best = b; }
			if (f2 > top) { top = f2; best = c; }
			if (f3 > top) { best = e; }
			out[3] = d.K[best];
			if (sum > 1e-6) {
				var ca = d.colors[d.K[a]] || d.colors[0], cb = d.colors[d.K[b]] || d.colors[0];
				var cc = d.colors[d.K[c]] || d.colors[0], ce = d.colors[d.K[e]] || d.colors[0];
				for (var n = 0; n < 3; n++) out[4 + n] = (ca[n] * f0 + cb[n] * f1 + cc[n] * f2 + ce[n] * f3) / sum;
			} else {
				out[4] = out[5] = out[6] = 200;
			}
		}
		return out;
	}

	// ---------------------------------------------------------------- screen <-> world

	// Dynmap projections are affine at a fixed height, so three points define both ways.
	var view = null;

	function computeView() {
		var proj = dynmap.getProjection && dynmap.getProjection();
		if (!proj || !dynmap.world) return null;
		var y = (dynmap.world.sealevel || 63) + 1;
		function at(x, z) { return map.latLngToContainerPoint(proj.fromLocationToLatLng({ x: x, y: y, z: z })); }
		var o = at(0, 0), px = at(1024, 0), pz = at(0, 1024);
		var ax = [(px.x - o.x) / 1024, (px.y - o.y) / 1024], az = [(pz.x - o.x) / 1024, (pz.y - o.y) / 1024];
		var det = ax[0] * az[1] - az[0] * ax[1];
		if (!isFinite(det) || Math.abs(det) < 1e-12) return null;
		var size = map.getSize();
		return { o: [o.x, o.y], ax: ax, az: az, det: det, w: size.x, h: size.y,
			blocksPerPx: 1 / Math.sqrt(Math.abs(det)) };
	}

	function toScreen(x, z, out) {
		out[0] = view.o[0] + x * view.ax[0] + z * view.az[0];
		out[1] = view.o[1] + x * view.ax[1] + z * view.az[1];
		return out;
	}

	function toWorld(sx, sy, out) {
		var dx = sx - view.o[0], dy = sy - view.o[1];
		out[0] = (dx * view.az[1] - dy * view.az[0]) / view.det;
		out[1] = (view.ax[0] * dy - view.ax[1] * dx) / view.det;
		return out;
	}

	/** Draw in block coordinates: x east, z south. Circles come out as the map's ellipses. */
	function worldSpace(ctx) {
		ctx.setTransform(DPR * view.ax[0], DPR * view.ax[1], DPR * view.az[0], DPR * view.az[1], DPR * view.o[0], DPR * view.o[1]);
	}

	function screenSpace(ctx) {
		ctx.setTransform(DPR, 0, 0, DPR, 0, 0);
	}

	/** Blocks spanning a number of screen pixels. */
	function px(n) {
		return n * view.blocksPerPx;
	}

	/** Screen rectangle of a world box, for culling. */
	function screenBox(x0, z0, x1, z1) {
		var p = [0, 0], minX = 1e9, minY = 1e9, maxX = -1e9, maxY = -1e9;
		var xs = [x0, x1, x1, x0], zs = [z0, z0, z1, z1];
		for (var i = 0; i < 4; i++) {
			toScreen(xs[i], zs[i], p);
			minX = Math.min(minX, p[0]); maxX = Math.max(maxX, p[0]);
			minY = Math.min(minY, p[1]); maxY = Math.max(maxY, p[1]);
		}
		return { x0: minX, y0: minY, x1: maxX, y1: maxY,
			visible: maxX > 0 && maxY > 0 && minX < view.w && minY < view.h };
	}

	// ---------------------------------------------------------------- noise

	// Tileable value-noise fbm, 0..1, for cloud texture.
	var NOISE = 128, noiseTex = (function() {
		var tex = new Float32Array(NOISE * NOISE), seed = 1337;
		function rnd() { seed = (seed * 16807) % 2147483647; return seed / 2147483647; }
		var amp = 0.5, total = 0;
		for (var period = 8; period <= 64; period *= 2) {
			var lattice = new Float32Array(period * period);
			for (var i = 0; i < lattice.length; i++) lattice[i] = rnd();
			var cell = NOISE / period;
			for (var y = 0; y < NOISE; y++)
				for (var x = 0; x < NOISE; x++) {
					var gx = x / cell, gy = y / cell, ix = Math.floor(gx), iy = Math.floor(gy);
					var fx = gx - ix, fy = gy - iy;
					fx = fx * fx * (3 - 2 * fx); fy = fy * fy * (3 - 2 * fy);
					var a = lattice[(iy % period) * period + ix % period], b = lattice[(iy % period) * period + (ix + 1) % period];
					var c = lattice[((iy + 1) % period) * period + ix % period], e = lattice[((iy + 1) % period) * period + (ix + 1) % period];
					tex[y * NOISE + x] += amp * (a + (b - a) * fx + (c - a) * fy + (a - b - c + e) * fx * fy);
				}
			total += amp;
			amp *= 0.55;
		}
		var lo = 1, hi = 0;
		for (var k = 0; k < tex.length; k++) { tex[k] /= total; lo = Math.min(lo, tex[k]); hi = Math.max(hi, tex[k]); }
		for (var m = 0; m < tex.length; m++) tex[m] = (tex[m] - lo) / (hi - lo);
		return tex;
	})();

	function noise(u, v) {
		u -= Math.floor(u / NOISE) * NOISE;
		v -= Math.floor(v / NOISE) * NOISE;
		var x0 = u | 0, y0 = v | 0, x1 = (x0 + 1) % NOISE, y1 = (y0 + 1) % NOISE, fx = u - x0, fy = v - y0;
		var a = noiseTex[y0 * NOISE + x0], b = noiseTex[y0 * NOISE + x1], c = noiseTex[y1 * NOISE + x0], e = noiseTex[y1 * NOISE + x1];
		return a + (b - a) * fx + (c - a) * fy + (a - b - c + e) * fx * fy;
	}

	// ---------------------------------------------------------------- canvases

	var pane = map.createPane('ucucraftWeather');
	pane.style.zIndex = 350;
	pane.style.pointerEvents = 'none';

	/** depth orders the canvases: wind colours, streamlines, fog, cyclones, events. */
	function makeCanvas(depth) {
		var c = L.DomUtil.create('canvas', 'leaflet-zoom-hide');
		c.style.position = 'absolute';
		c.style.pointerEvents = 'none';
		c.style.zIndex = depth;
		pane.appendChild(c);
		return c;
	}

	function place(canvas) {
		var size = map.getSize();
		if (canvas.width !== Math.round(size.x * DPR) || canvas.height !== Math.round(size.y * DPR)) {
			canvas.width = Math.round(size.x * DPR);
			canvas.height = Math.round(size.y * DPR);
			canvas.style.width = size.x + 'px';
			canvas.style.height = size.y + 'px';
		}
		L.DomUtil.setPosition(canvas, map.containerPointToLayerPoint([0, 0]));
	}

	function clear(ctx) {
		ctx.setTransform(1, 0, 0, 1, 0, 0);
		ctx.clearRect(0, 0, ctx.canvas.width, ctx.canvas.height);
	}

	/**
	 * Paints per-pixel colour over a screen rectangle at a coarse step, then scales it up smoothly.
	 * blur (screen pixels) hides the staircase that plain upscaling leaves on sharp edges.
	 */
	function raster(ctx, x0, y0, x1, y1, step, pixel, blur) {
		x0 = Math.max(0, Math.floor(x0)); y0 = Math.max(0, Math.floor(y0));
		x1 = Math.min(view.w, Math.ceil(x1)); y1 = Math.min(view.h, Math.ceil(y1));
		var w = Math.ceil((x1 - x0) / step), h = Math.ceil((y1 - y0) / step);
		if (w <= 0 || h <= 0) return;
		var small = raster.canvas || (raster.canvas = document.createElement('canvas'));
		if (small.width < w || small.height < h) { small.width = Math.max(w, small.width); small.height = Math.max(h, small.height); }
		var sctx = small.getContext('2d'), img = sctx.createImageData(w, h), out = img.data, pos = [0, 0];
		for (var j = 0; j < h; j++)
			for (var i = 0; i < w; i++) {
				toWorld(x0 + i * step + step / 2, y0 + j * step + step / 2, pos);
				pixel(pos[0], pos[1], out, (j * w + i) * 4);
			}
		sctx.putImageData(img, 0, 0);
		screenSpace(ctx);
		ctx.imageSmoothingEnabled = true;
		if (blur) ctx.filter = 'blur(' + (blur * DPR).toFixed(1) + 'px)';
		ctx.drawImage(small, 0, 0, w, h, x0, y0, w * step, h * step);
		if (blur) ctx.filter = 'none';
	}

	// ---------------------------------------------------------------- wind

	// Soft palette by strength (1 = 100 %); opacity rises with speed so calm air shows the terrain.
	var STOPS = [
		[0.00, [70, 92, 160]], [0.12, [60, 122, 178]], [0.25, [62, 158, 170]], [0.40, [70, 168, 112]],
		[0.55, [128, 186, 76]], [0.70, [214, 196, 72]], [0.85, [232, 150, 60]], [1.05, [222, 92, 60]],
		[1.30, [196, 52, 82]], [1.65, [170, 60, 150]], [2.10, [118, 72, 172]], [2.60, [232, 222, 246]]
	];
	var LUT_MAX = 2.6, LUT = (function() {
		var lut = new Uint8ClampedArray(256 * 4);
		for (var n = 0; n < 256; n++) {
			var s = n / 255 * LUT_MAX, j = 1;
			while (j < STOPS.length - 1 && STOPS[j][0] < s) j++;
			var a = STOPS[j - 1], b = STOPS[j], t = clamp((s - a[0]) / (b[0] - a[0]), 0, 1);
			for (var c = 0; c < 3; c++) lut[n * 4 + c] = a[1][c] + (b[1][c] - a[1][c]) * t;
			lut[n * 4 + 3] = 255 * windOpacity * (0.22 + 0.78 * smooth(0.06, 1.0, s));
		}
		return lut;
	})();

	var windField = { name: 'Wind', active: false };
	var particles = [], TRAIL = 14, sbuf = [0, 0, 0];

	function paintWindField() {
		if (!windField.canvas) return;
		var ctx = windField.canvas.getContext('2d');
		place(windField.canvas);
		clear(ctx);
		if (!data || !view) return;
		var b = screenBox(data.x0, data.z0, data.x1, data.z1);
		raster(ctx, b.x0, b.y0, b.x1, b.y1, 4, function(x, z, out, o) {
			if (!sample(x, z, sbuf)) return;
			var n = Math.min(255, Math.round(Math.sqrt(sbuf[0] * sbuf[0] + sbuf[1] * sbuf[1]) / LUT_MAX * 255)) * 4;
			out[o] = LUT[n]; out[o + 1] = LUT[n + 1]; out[o + 2] = LUT[n + 2]; out[o + 3] = LUT[n + 3];
		});
	}

	function spawn(p) {
		var pos = toWorld(Math.random() * view.w, Math.random() * view.h, [0, 0]);
		p.x = pos[0];
		p.z = pos[1];
		p.age = 0;
		p.life = 70 + Math.floor(Math.random() * 110);
		p.n = 0;
		p.speed = 0;
		if (!p.sx) { p.sx = new Float32Array(TRAIL); p.sy = new Float32Array(TRAIL); }
		return p;
	}

	function resetParticles() {
		particles = [];
		if (!view || !data) return;
		var n = Math.min(3000, Math.round(view.w * view.h / 1100 * density));
		for (var i = 0; i < n; i++) {
			var p = spawn({});
			p.age = Math.floor(Math.random() * p.life);
			particles.push(p);
		}
	}

	function stepParticles(dt) {
		var s = [0, 0, 0], a = [0, 0], k = dt * 60;
		for (var i = 0; i < particles.length; i++) {
			var p = particles[i];
			if (++p.age > p.life || !sample(p.x, p.z, s)) { spawn(p); continue; }
			var speed = Math.sqrt(s[0] * s[0] + s[1] * s[1]);
			var sx = s[0] * view.ax[0] + s[1] * view.az[0], sy = s[0] * view.ax[1] + s[1] * view.az[1];
			var screen = Math.sqrt(sx * sx + sy * sy);
			p.speed = speed;
			if (screen > 1e-9) {
				// Screen speed follows wind strength and is the same at every zoom.
				var t = (0.45 + 2.1 * Math.min(speed, 2)) * k / screen;
				p.x += s[0] * t;
				p.z += s[1] * t;
			}
			toScreen(p.x, p.z, a);
			if (a[0] < -20 || a[1] < -20 || a[0] > view.w + 20 || a[1] > view.h + 20) { spawn(p); continue; }
			var head = p.n % TRAIL;
			p.sx[head] = a[0];
			p.sy[head] = a[1];
			p.n++;
		}
	}

	// Trails are redrawn whole each frame from each particle's recent positions: tapered, no ghosting.
	var BUCKETS = 4, SPEEDS = 3;

	function drawParticles(ctx) {
		clear(ctx);
		screenSpace(ctx);
		ctx.lineCap = 'round';
		for (var sp = 0; sp < SPEEDS; sp++)
			for (var b = 0; b < BUCKETS; b++) {
				ctx.beginPath();
				var any = false;
				for (var i = 0; i < particles.length; i++) {
					var p = particles[i];
					var level = p.speed < 0.35 ? 0 : p.speed < 0.8 ? 1 : 2;
					if (level !== sp) continue;
					var len = Math.min(p.n, TRAIL);
					if (len < 2) continue;
					// Segment j joins ages j+1 and j (0 = newest); buckets group segments by age.
					var from = Math.floor(b * (len - 1) / BUCKETS), to = Math.floor((b + 1) * (len - 1) / BUCKETS);
					for (var j = from; j < to; j++) {
						var i0 = (p.n - 1 - j) % TRAIL, i1 = (p.n - 2 - j) % TRAIL;
						ctx.moveTo(p.sx[i1], p.sy[i1]);
						ctx.lineTo(p.sx[i0], p.sy[i0]);
						any = true;
					}
				}
				if (!any) continue;
				var fade = 1 - b / BUCKETS;
				ctx.strokeStyle = 'rgba(255,255,255,' + (fade * (0.42 + 0.26 * sp)).toFixed(3) + ')';
				ctx.lineWidth = (0.7 + 0.55 * sp) * (0.55 + 0.45 * fade);
				ctx.stroke();
			}
	}

	// ---------------------------------------------------------------- fog clouds

	var fogLayer = { name: 'Fog clouds', active: false, fps: 12 };
	var FLOW_PERIOD = 12, FLOW_SPEED = 28;
	// Blocks per noise unit. Banks are a few hundred blocks across at every zoom, with wisps
	// on top that fade out when zoomed too far for the samples to resolve them.
	var FOG_BANKS = 36, FOG_WISPS = 9;

	function drawFog(ctx, t) {
		clear(ctx);
		if (!data || !view || data.maxFog < data.fogThreshold) return;
		var th = data.fogThreshold, s = [0, 0, 0, 0, 0, 0, 0];
		var ph1 = (t / FLOW_PERIOD) % 1, ph2 = (ph1 + 0.5) % 1, w1 = 1 - Math.abs(2 * ph1 - 1), w2 = 1 - w1;
		var d1 = ph1 * FLOW_PERIOD * FLOW_SPEED, d2 = ph2 * FLOW_PERIOD * FLOW_SPEED;
		var step = clamp(Math.round(Math.sqrt(view.w * view.h / 40000)), 3, 6);
		var spacing = view.blocksPerPx * step;                       // blocks between samples
		var wisps = 0.3 * (1 - smooth(3, 10, spacing));
		var soft = 0.16 + 0.2 * smooth(4, 40, spacing);              // softer edges from far away
		var b = screenBox(data.x0, data.z0, data.x1, data.z1);
		raster(ctx, b.x0, b.y0, b.x1, b.y1, step, function(x, z, out, o) {
			if (!sample(x, z, s) || s[2] < th) return;
			var cover = smooth(th, th + 0.35, s[2]);
			// Two phases of a looping flow: the texture drifts with the local wind without smearing.
			var n = w1 * noise((x - s[0] * d1) / FOG_BANKS, (z - s[1] * d1) / FOG_BANKS)
				+ w2 * noise((x - s[0] * d2) / FOG_BANKS + 41, (z - s[1] * d2) / FOG_BANKS + 17);
			if (wisps > 0) n = (1 - wisps) * n + wisps * noise((x - s[0] * d1 * 1.5) / FOG_WISPS + 7, (z - s[1] * d1 * 1.5) / FOG_WISPS + 3);
			var edge = 0.74 - 0.56 * cover;
			var a = smooth(edge - soft, edge + soft, n) * (0.3 + 0.7 * cover);
			if (a <= 0.01) return;
			var lift = 0.9 + 0.25 * (n - 0.5);
			out[o] = clamp(s[4] * lift + 22, 0, 255);
			out[o + 1] = clamp(s[5] * lift + 22, 0, 255);
			out[o + 2] = clamp(s[6] * lift + 26, 0, 255);
			out[o + 3] = 255 * fogOpacity * 0.8 * a;
		}, step * 0.9);
		// Close in, a soft shadow lifts the clouds off the terrain; from far away it only muddies the map.
		if (view.blocksPerPx > 3) return;
		var shadow = drawFog.shadow || (drawFog.shadow = document.createElement('canvas'));
		shadow.width = ctx.canvas.width;
		shadow.height = ctx.canvas.height;
		var sh = shadow.getContext('2d');
		sh.drawImage(ctx.canvas, 0, 0);
		sh.globalCompositeOperation = 'source-in';
		sh.fillStyle = 'rgba(20, 26, 34, 0.25)';
		sh.fillRect(0, 0, shadow.width, shadow.height);
		sh.globalCompositeOperation = 'source-over';
		ctx.setTransform(1, 0, 0, 1, 0, 0);
		ctx.globalCompositeOperation = 'destination-over';
		ctx.drawImage(shadow, 4 * DPR, 6 * DPR);
		ctx.globalCompositeOperation = 'source-over';
	}

	// ---------------------------------------------------------------- cyclones

	var cycloneLayer = { name: 'Cyclones', active: false, fps: 24 };
	var COMPASS = ['N', 'NE', 'E', 'SE', 'S', 'SW', 'W', 'NW'];

	function compass(vx, vz) {
		var heading = (Math.atan2(vx, -vz) * 180 / Math.PI + 360) % 360;
		return COMPASS[Math.round(heading / 45) % 8];
	}

	function cycloneLabel(c) {
		return c.strength < 0.05 ? 'Cyclone, dying out' : 'Cyclone ' + Math.round(c.strength * 100) + '%';
	}

	/** Where a cyclone is now: the sampled position moved on by its velocity. */
	function cyclonePos(c) {
		var sim = elapsed() * data.timescale;
		return [c.x + c.vx * sim, c.z + c.vz * sim];
	}

	function drawCyclones(ctx, t) {
		clear(ctx);
		if (!data || !view) return;
		for (var i = 0; i < data.cyclones.length; i++) drawCyclone(ctx, data.cyclones[i], t);
	}

	function drawCyclone(ctx, c, t) {
		var pos = cyclonePos(c), cx = pos[0], cz = pos[1], R = c.r, k = clamp(c.strength, 0, 1.3);
		var spin = c.spin || 1, eye = 0.06;
		if (!screenBox(cx - R * 3, cz - R * 3, cx + R * 3, cz + R * 3).visible) return;
		drawTrack(ctx, c, cx, cz, R);
		var rb = screenBox(cx - R, cz - R, cx + R, cz + R);
		if (!rb.visible) return;
		var size = Math.max(rb.x1 - rb.x0, rb.y1 - rb.y0);
		var step = size < 300 ? 2 : size < 900 ? 3 : 4;
		raster(ctx, rb.x0, rb.y0, rb.x1, rb.y1, step, function(x, z, out, o) {
			var dx = x - cx, dz = z - cz, d = Math.sqrt(dx * dx + dz * dz), rho = d / R;
			if (rho >= 1) return;
			var theta = Math.atan2(dz, dx);
			// Bands trail the rotation and turn with the winds; inner cloud turns faster.
			var turn = -spin * t * 0.32 * (1.25 - 0.7 * rho);
			var arm = theta - spin * 2.4 * Math.log(Math.max(rho, eye) / eye) - turn;
			var rot = theta - turn;
			var tex = noise(Math.cos(rot) * d / 9 + 64, Math.sin(rot) * d / 9 + 64);
			var bands = Math.pow(0.5 + 0.5 * Math.cos(2 * arm + 2.2 * tex), 1.7);
			var env = smooth(eye * 0.8, eye * 1.6, rho) * (1 - smooth(0.42, 1, rho));
			var wall = Math.exp(-Math.pow((rho - 0.13) / 0.055, 2));
			var dens = clamp(wall * 1.05 + bands * env * (1.0 - 0.45 * rho) + 0.14 * env * tex, 0, 1);
			dens *= (0.55 + 0.45 * tex) * (0.35 + 0.65 * Math.min(1, k));
			if (rho < eye) dens *= 0.15;
			if (dens < 0.02) return;
			var lum = 168 + 84 * dens;
			out[o] = lum - 6; out[o + 1] = lum; out[o + 2] = lum + 6;
			out[o + 3] = 255 * Math.min(0.92, dens * 1.05);
		});
		var p = toScreen(cx + R * 0.72, cz - R * 0.72, [0, 0]);
		screenSpace(ctx);
		ctx.font = '600 12px sans-serif';
		ctx.fillStyle = 'rgba(255,255,255,0.92)';
		ctx.shadowColor = 'rgba(0,0,0,0.6)';
		ctx.shadowBlur = 3;
		ctx.fillText(cycloneLabel(c), p[0], p[1]);
		ctx.shadowBlur = 0;
	}

	/** Past positions as dots; ahead, a widening cone along the current motion. */
	function drawTrack(ctx, c, cx, cz, R) {
		worldSpace(ctx);
		var track = c.track || [];
		if (track.length > 1) {
			ctx.strokeStyle = 'rgba(255,255,255,0.35)';
			ctx.lineWidth = px(1.5);
			ctx.beginPath();
			ctx.moveTo(track[0][0], track[0][1]);
			for (var i = 1; i < track.length; i++) ctx.lineTo(track[i][0], track[i][1]);
			ctx.lineTo(cx, cz);
			ctx.stroke();
			ctx.fillStyle = 'rgba(255,255,255,0.7)';
			for (var j = 0; j < track.length; j += 4) {
				ctx.beginPath();
				ctx.arc(track[j][0], track[j][1], px(2.2), 0, Math.PI * 2);
				ctx.fill();
			}
		}
		var speed = Math.sqrt(c.vx * c.vx + c.vz * c.vz);
		if (speed < 1e-4) return;
		var left = Math.max(0, c.life - c.age - elapsed() * data.timescale);
		var horizon = Math.min(left, 300 * data.timescale), reach = Math.min(speed * horizon, R * 2.5);
		if (reach < R * 0.1) return;
		var ux = c.vx / speed, uz = c.vz / speed, nx = -uz, nz = ux;
		// The cone widens with distance, so a slow storm gets a short narrow cone rather than a fan.
		var w0 = R * 0.08, w1 = Math.min(R * 0.45, w0 + reach * 0.35);
		var ex = cx + ux * reach, ez = cz + uz * reach;
		ctx.fillStyle = 'rgba(255,255,255,0.06)';
		ctx.beginPath();
		ctx.moveTo(cx + nx * w0, cz + nz * w0);
		ctx.lineTo(ex + nx * w1, ez + nz * w1);
		ctx.arc(ex, ez, w1, Math.atan2(nz, nx), Math.atan2(-nz, -nx), true);
		ctx.lineTo(cx - nx * w0, cz - nz * w0);
		ctx.closePath();
		ctx.fill();
		ctx.setLineDash([px(6), px(6)]);
		ctx.strokeStyle = 'rgba(255,255,255,0.55)';
		ctx.lineWidth = px(1.4);
		ctx.beginPath();
		ctx.moveTo(cx, cz);
		ctx.lineTo(ex, ez);
		ctx.stroke();
		ctx.setLineDash([]);
		for (var n = 1; n <= 4; n++) {
			ctx.beginPath();
			ctx.arc(cx + ux * reach * n / 4, cz + uz * reach * n / 4, px(3), 0, Math.PI * 2);
			ctx.stroke();
		}
	}

	// ---------------------------------------------------------------- events

	var eventLayer = { name: 'Event effects', active: false, fps: 30 };
	var fx = {};          // per-event particle state, by event id
	var meteors = [];

	function eventId(e) {
		return e.key + '@' + Math.round(e.x || 0) + ',' + Math.round(e.z || 0) + (e.box ? ':' + e.box.join(',') : '');
	}

	function title(key) {
		var k = String(key).replace(/^worldevent:/, '').replace(/_/g, ' ');
		return k.charAt(0).toUpperCase() + k.slice(1);
	}

	function ageOf(e) {
		return (e.age || 0) + elapsed();
	}

	function rand(seed) {
		var x = Math.sin(seed * 12.9898) * 43758.5453;
		return x - Math.floor(x);
	}

	function glow(ctx, x, z, r, rgb, alpha) {
		if (!(r > 0) || !(alpha > 0)) return;
		var g = ctx.createRadialGradient(x, z, 0, x, z, r);
		g.addColorStop(0, 'rgba(' + rgb + ',' + Math.min(1, alpha) + ')');
		g.addColorStop(1, 'rgba(' + rgb + ',0)');
		ctx.fillStyle = g;
		ctx.beginPath();
		ctx.arc(x, z, r, 0, Math.PI * 2);
		ctx.fill();
	}

	function list(state, name) {
		return state[name] || (state[name] = []);
	}

	var DRAW = {
		volcanic_eruption: function(ctx, e, t, st, dt) {
			var age = ageOf(e), erupting = age >= (e.warning || 0), k = clamp(e.strength, 0, 1), R = e.r;
			var pulse = 0.5 + 0.5 * Math.sin(t * (erupting ? 7 : 2.5));
			if (!erupting) {
				glow(ctx, e.x, e.z, px(28) + R * 0.05 * pulse, '255,170,60', 0.35 + 0.25 * pulse);
				ctx.strokeStyle = 'rgba(255,170,60,' + (0.4 + 0.4 * pulse) + ')';
				ctx.lineWidth = px(2);
				ctx.beginPath();
				ctx.arc(e.x, e.z, R * (0.08 + 0.04 * pulse), 0, Math.PI * 2);
				ctx.stroke();
			} else {
				glow(ctx, e.x, e.z, R * 0.25, '255,90,30', 0.25 + 0.2 * k * pulse);
				glow(ctx, e.x, e.z, px(10) + R * 0.05, '255,220,120', 0.9 * k);
			}
			// Ash (or steam before the blast) drifts downwind and spreads toward the ash radius.
			var ash = list(st, 'ash'), s = [0, 0, 0];
			st.debt = (st.debt || 0) + (erupting ? 14 * (0.3 + k) : 3) * dt;
			while (st.debt >= 1) {
				st.debt--;
				var a = Math.random() * Math.PI * 2;
				ash.push({ x: e.x + Math.cos(a) * R * 0.02, z: e.z + Math.sin(a) * R * 0.02, age: 0,
					life: erupting ? 9 + Math.random() * 6 : 4 + Math.random() * 3, size: 0.05 + Math.random() * 0.05 });
			}
			for (var i = ash.length - 1; i >= 0; i--) {
				var p = ash[i];
				p.age += dt;
				if (p.age > p.life) { ash.splice(i, 1); continue; }
				var wx = 0.3, wz = 0;
				if (sample(p.x, p.z, s)) { wx = s[0]; wz = s[1]; }
				var drift = R * 0.16 * dt;
				p.x += (wx * 0.9 + (Math.random() - 0.5) * 0.6) * drift;
				p.z += (wz * 0.9 + (Math.random() - 0.5) * 0.6) * drift;
				var f = p.age / p.life, r = R * (p.size + f * (erupting ? 0.32 : 0.1));
				glow(ctx, p.x, p.z, r, erupting ? '58,48,43' : '205,205,205',
					(erupting ? 0.32 : 0.2) * (1 - f) * Math.min(1, p.age));
			}
			if (!erupting) return;
			// Lava bombs and lightning in the plume.
			var bombs = list(st, 'bombs');
			if (Math.random() < 6 * k * dt)
				bombs.push({ a: Math.random() * Math.PI * 2, d: 0, v: R * (0.12 + Math.random() * 0.1), life: 1 + Math.random() * 0.6, age: 0 });
			ctx.fillStyle = 'rgba(255,140,40,0.95)';
			for (var b = bombs.length - 1; b >= 0; b--) {
				var q = bombs[b];
				q.age += dt;
				if (q.age > q.life) { bombs.splice(b, 1); continue; }
				q.d += q.v * dt;
				ctx.beginPath();
				ctx.arc(e.x + Math.cos(q.a) * q.d, e.z + Math.sin(q.a) * q.d, px(2.4), 0, Math.PI * 2);
				ctx.fill();
			}
			if (Math.random() < 0.8 * k * dt) st.flash = { t: t, a: Math.random() * Math.PI * 2 };
			if (st.flash && t - st.flash.t < 0.18) {
				ctx.strokeStyle = 'rgba(235,240,255,0.9)';
				ctx.lineWidth = px(1.6);
				ctx.beginPath();
				ctx.moveTo(e.x, e.z);
				for (var seg = 1; seg <= 5; seg++) {
					var rr = R * 0.05 * seg, jit = (rand(st.flash.t * 100 + seg) - 0.5) * 0.7;
					ctx.lineTo(e.x + Math.cos(st.flash.a + jit) * rr, e.z + Math.sin(st.flash.a + jit) * rr);
				}
				ctx.stroke();
			}
		},

		tsunami: function(ctx, e, t) {
			var age = ageOf(e), inland = e.inland || [1, 0], ux = inland[0], uz = inland[1], nx = -uz, nz = ux;
			var width = e.width || e.r, front = -(e.start || 110) + Math.max(0, age - (e.warning || 0)) * (e.speed || 18);
			var k = clamp(e.strength, 0, 1);
			function line(f, half) {
				for (var s = 0; s <= 16; s++) {
					var a = -half + 2 * half * s / 16, bend = -Math.pow(a / half, 2) * width * 0.12;
					var x = e.x + ux * (f + bend) + nx * a, z = e.z + uz * (f + bend) + nz * a;
					if (s === 0) ctx.moveTo(x, z); else ctx.lineTo(x, z);
				}
			}
			if (age < (e.warning || 0)) {
				var blink = 0.5 + 0.5 * Math.sin(t * 6);
				ctx.setLineDash([px(8), px(6)]);
				ctx.lineDashOffset = -t * px(20);
				ctx.strokeStyle = 'rgba(255,80,60,' + (0.45 + 0.4 * blink) + ')';
				ctx.lineWidth = px(2.5);
				ctx.beginPath();
				line(0, width);
				ctx.stroke();
				ctx.setLineDash([]);
			}
			// Water drawn up behind the crest, then the crests themselves.
			var g = ctx.createLinearGradient(e.x + ux * (front - 90), e.z + uz * (front - 90), e.x + ux * front, e.z + uz * front);
			g.addColorStop(0, 'rgba(20,70,140,0)');
			g.addColorStop(1, 'rgba(30,110,190,' + 0.45 * k + ')');
			ctx.fillStyle = g;
			ctx.beginPath();
			ctx.moveTo(e.x + ux * (front - 90) + nx * width, e.z + uz * (front - 90) + nz * width);
			ctx.lineTo(e.x + ux * front + nx * width, e.z + uz * front + nz * width);
			ctx.lineTo(e.x + ux * front - nx * width, e.z + uz * front - nz * width);
			ctx.lineTo(e.x + ux * (front - 90) - nx * width, e.z + uz * (front - 90) - nz * width);
			ctx.fill();
			for (var i = 0; i < 4; i++) {
				var f = front - i * 24 - (t * 10) % 24;
				ctx.strokeStyle = 'rgba(220,245,255,' + (0.9 - i * 0.2) * k + ')';
				ctx.lineWidth = px(3.2 - i * 0.6);
				ctx.beginPath();
				line(f, width * (1 - i * 0.06));
				ctx.stroke();
			}
			if (front > 0) {
				var run = clamp(front / (e.runUp || 90), 0, 1);
				ctx.fillStyle = 'rgba(235,250,255,' + 0.35 * (1 - run) * k + ')';
				for (var n = 0; n < 30; n++) {
					var across = (rand(n + 1) * 2 - 1) * width, back = rand(n + 7) * Math.min(front, 60);
					ctx.beginPath();
					ctx.arc(e.x + ux * (front - back) + nx * across, e.z + uz * (front - back) + nz * across, px(2), 0, Math.PI * 2);
					ctx.fill();
				}
			}
		},

		earthquake: function(ctx, e, t) {
			var age = ageOf(e), R = e.r, speed = e.speed || 48, every = e.interval || 5, start = e.warning || 3;
			var shake = px(2.5) * clamp(e.strength, 0, 1);
			var jx = (Math.random() - 0.5) * shake, jz = (Math.random() - 0.5) * shake;
			glow(ctx, e.x + jx, e.z + jz, px(14), '255,200,120', 0.8);
			ctx.strokeStyle = 'rgba(255,210,150,0.9)';
			ctx.lineWidth = px(1.6);
			ctx.beginPath();
			for (var a = 0; a < 6; a++) {
				var ang = a * Math.PI / 3 + t;
				ctx.moveTo(e.x + jx, e.z + jz);
				ctx.lineTo(e.x + jx + Math.cos(ang) * px(10), e.z + jz + Math.sin(ang) * px(10));
			}
			ctx.stroke();
			// One ring per shock; each aftershock is weaker, as in the game.
			for (var n = 0; n < 60; n++) {
				var r = (age - start - n * every) * speed;
				if (r < 0) break;
				if (r > R) continue;
				var fade = Math.pow(0.78, n) * (1 - r / R);
				ctx.strokeStyle = 'rgba(255,170,90,' + 0.85 * fade + ')';
				ctx.lineWidth = px(3) * (0.5 + fade);
				ctx.beginPath();
				ctx.arc(e.x, e.z, r, 0, Math.PI * 2);
				ctx.stroke();
				ctx.strokeStyle = 'rgba(255,240,200,' + 0.4 * fade + ')';
				ctx.lineWidth = px(1);
				ctx.beginPath();
				ctx.arc(e.x, e.z, Math.max(0, r - px(6)), 0, Math.PI * 2);
				ctx.stroke();
			}
		},

		heat_wave: function(ctx, e, t) {
			var R = e.r, k = clamp(e.strength, 0, 1);
			glow(ctx, e.x, e.z, R, '255,120,40', 0.26 * k);
			for (var i = 0; i < 6; i++) {
				var f = (i / 6 + t * 0.025) % 1, r = R * (0.1 + 0.9 * f);
				ctx.strokeStyle = 'rgba(255,190,110,' + 0.35 * k * (1 - f) + ')';
				ctx.lineWidth = px(1.6);
				ctx.beginPath();
				for (var s = 0; s <= 72; s++) {
					var a = s / 72 * Math.PI * 2, rr = r + R * 0.015 * Math.sin(a * 9 + t * 2.4 + i);
					if (s === 0) ctx.moveTo(e.x + Math.cos(a) * rr, e.z + Math.sin(a) * rr);
					else ctx.lineTo(e.x + Math.cos(a) * rr, e.z + Math.sin(a) * rr);
				}
				ctx.stroke();
			}
		},

		cold_snap: function(ctx, e, t, st, dt) {
			var R = e.r, k = clamp(e.strength, 0, 1);
			glow(ctx, e.x, e.z, R, '150,210,255', 0.24 * k);
			var flakes = list(st, 'flakes'), s = [0, 0, 0];
			while (flakes.length < 70) {
				var a = Math.random() * Math.PI * 2, d = Math.sqrt(Math.random()) * R;
				flakes.push({ x: e.x + Math.cos(a) * d, z: e.z + Math.sin(a) * d, spin: Math.random() * 6, size: 3 + Math.random() * 4 });
			}
			ctx.strokeStyle = 'rgba(240,250,255,' + 0.85 * k + ')';
			ctx.lineWidth = px(1);
			ctx.beginPath();
			for (var i = flakes.length - 1; i >= 0; i--) {
				var fl = flakes[i];
				if (sample(fl.x, fl.z, s)) { fl.x += s[0] * R * 0.03 * dt; fl.z += (s[1] + 0.2) * R * 0.03 * dt; }
				if (Math.hypot(fl.x - e.x, fl.z - e.z) > R) { flakes.splice(i, 1); continue; }
				var size = px(fl.size), rot = fl.spin + t * 0.6;
				for (var arm = 0; arm < 3; arm++) {
					var ang = rot + arm * Math.PI / 3, ox = Math.cos(ang) * size, oz = Math.sin(ang) * size;
					ctx.moveTo(fl.x - ox, fl.z - oz);
					ctx.lineTo(fl.x + ox, fl.z + oz);
				}
			}
			ctx.stroke();
		},

		sandstorm: function(ctx, e, t, st, dt) {
			var R = e.r, k = clamp(e.strength, 0, 1), wind = e.wind || [0.8, 0];
			glow(ctx, e.x, e.z, R, '201,154,85', 0.38 * k);
			var dust = list(st, 'dust');
			while (dust.length < 160) {
				var a = Math.random() * Math.PI * 2, d = Math.sqrt(Math.random()) * R;
				dust.push({ x: e.x + Math.cos(a) * d, z: e.z + Math.sin(a) * d, life: 1 + Math.random() * 2, age: 0 });
			}
			ctx.strokeStyle = 'rgba(235,200,140,' + 0.75 * k + ')';
			ctx.lineWidth = px(1.3);
			ctx.lineCap = 'round';
			ctx.beginPath();
			for (var i = dust.length - 1; i >= 0; i--) {
				var p = dust[i];
				p.age += dt;
				var dx = p.x - e.x, dz = p.z - e.z, dist = Math.sqrt(dx * dx + dz * dz) || 1;
				var vx = wind[0] * R * 0.25 + (-dz / dist) * R * 0.08, vz = wind[1] * R * 0.25 + (dx / dist) * R * 0.08;
				ctx.moveTo(p.x, p.z);
				p.x += vx * dt;
				p.z += vz * dt;
				ctx.lineTo(p.x + vx * 0.06, p.z + vz * 0.06);
				if (p.age > p.life || dist > R) dust.splice(i, 1);
			}
			ctx.stroke();
		},

		// A tight dark spiral that turns fast, with a debris ring at the edge of its reach.
		tornado: function(ctx, e, t) {
			var k = clamp(e.strength, 0, 1), reach = e.reach || 16;
			var R = Math.max(reach * 2.5, px(14));
			glow(ctx, e.x, e.z, R * 1.4, '70,76,86', 0.45 * k);
			ctx.lineCap = 'round';
			for (var arm = 0; arm < 3; arm++) {
				ctx.strokeStyle = 'rgba(40,44,52,' + 0.85 * k + ')';
				ctx.lineWidth = px(2.2);
				ctx.beginPath();
				for (var i = 0; i <= 24; i++) {
					var f = i / 24, a = t * 4 + arm * Math.PI * 2 / 3 + f * 5.2, r = R * (0.08 + 0.92 * f);
					var x = e.x + Math.cos(a) * r, z = e.z + Math.sin(a) * r;
					if (i === 0) ctx.moveTo(x, z); else ctx.lineTo(x, z);
				}
				ctx.stroke();
			}
			ctx.fillStyle = 'rgba(150,120,90,' + 0.6 * k + ')';
			for (var d = 0; d < 18; d++) {
				var b = t * 3 + d * 0.35, rr = reach * (0.8 + 0.3 * Math.sin(d * 7.1 + t));
				ctx.beginPath();
				ctx.arc(e.x + Math.cos(b) * rr, e.z + Math.sin(b) * rr, px(1.3), 0, Math.PI * 2);
				ctx.fill();
			}
		},

		// Curtains seen from above: a bright green lower edge that fades poleward into violet, broken into
		// north-south rays that shimmer and slide along the ribbon. Two ribbons per belt fold over each other.
		aurora: function(ctx, e, t) {
			var k = clamp(e.strength, 0, 1), bands = e.bands || [];
			if (!bands.length || k <= 0) return;
			var step = clamp(Math.round(Math.sqrt(view.w * view.h / 50000)), 3, 6);
			var rayScale = Math.max(16, view.blocksPerPx * step * 1.4);
			ctx.globalCompositeOperation = 'lighter';
			for (var bi = 0; bi < bands.length; bi++) {
				var mid = (bands[bi][0] + bands[bi][1]) / 2, span = Math.max(240, bands[bi][1] - bands[bi][0]);
				var tail = span * 0.42, edge = Math.max(px(2.5), span * 0.03), seed = bi * 37;
				var box = screenBox(data.x0, mid - span, data.x1, mid + span * 0.5);
				if (!box.visible) continue;
				raster(ctx, box.x0, box.y0, box.x1, box.y1, step, function(x, z, out, o) {
					var best = 0, high = 0;
					for (var r = 0; r < 2; r++) {
						var line = mid + span * (0.2 * Math.sin(x / 1400 + t * 0.05 + r * 2.3 + seed)
							+ 0.06 * Math.sin(x / 420 - t * 0.17 + r * 1.1) + (r ? -0.16 : 0.04));
						var u = z - line;                  // positive = south of the lower edge
						var depth = tail * (r ? 0.7 : 1);
						var f = u > 0 ? Math.exp(-(u * u) / (edge * edge)) : Math.exp(u / depth);
						if (f < 0.02) continue;
						var rays = Math.pow(noise(x / rayScale + t * (r ? -0.35 : 0.45) + seed, r * 31 + t * 0.04), 1.8);
						var sweep = 0.6 + 0.4 * Math.sin(x / 600 - t * (0.6 + 0.2 * r) + r * 2);
						var v = f * (0.25 + 0.95 * rays) * sweep * (r ? 0.65 : 1);
						if (v > best) { best = v; high = u > 0 ? 0 : clamp(-u / depth, 0, 1); }
					}
					if (best < 0.03) return;
					var g = 1 - smooth(0.15, 0.85, high);       // 1 green at the edge, 0 violet high up
					out[o] = 150 - 95 * g + 40 * (1 - high) * (1 - g);
					out[o + 1] = 70 + 185 * g;
					out[o + 2] = 255 - 95 * g;
					out[o + 3] = 255 * Math.min(0.85, best * (0.35 + 0.65 * k));
				}, step * 0.7);
			}
			ctx.globalCompositeOperation = 'source-over';
		},

		solar_eclipse: function(ctx, e) {
			var k = clamp(e.strength, 0, 1), progress = clamp(ageOf(e) / (e.duration || 1), 0, 1);
			var span = data.x1 - data.x0, height = data.z1 - data.z0;
			var x = data.x0 - span * 0.15 + span * 1.3 * progress, z = data.z0 + height * (0.5 - 0.18 * Math.sin(progress * Math.PI));
			ctx.fillStyle = 'rgba(8,10,24,' + 0.16 * k + ')';
			ctx.fillRect(data.x0, data.z0, span, height);
			var r = span * 0.32, g = ctx.createRadialGradient(x, z, 0, x, z, r);
			g.addColorStop(0, 'rgba(4,4,12,' + 0.62 * k + ')');
			g.addColorStop(0.28, 'rgba(4,4,12,' + 0.55 * k + ')');
			g.addColorStop(1, 'rgba(4,4,12,0)');
			ctx.fillStyle = g;
			ctx.beginPath();
			ctx.arc(x, z, r, 0, Math.PI * 2);
			ctx.fill();
			ctx.strokeStyle = 'rgba(255,230,170,' + 0.35 * k + ')';
			ctx.lineWidth = px(2);
			ctx.beginPath();
			ctx.arc(x, z, r * 0.28, 0, Math.PI * 2);
			ctx.stroke();
		},

		blood_moon: function(ctx, e, t) {
			var k = clamp(e.strength, 0, 1), span = data.x1 - data.x0, height = data.z1 - data.z0;
			var pulse = 0.85 + 0.15 * Math.sin(t * 0.9);
			ctx.fillStyle = 'rgba(70,4,8,' + 0.22 * k * pulse + ')';
			ctx.fillRect(data.x0, data.z0, span, height);
			// A red glow from the moon's side of the map, drifting with the night.
			var x = data.x0 + span * (0.2 + 0.6 * clamp(ageOf(e) / (e.duration || 1), 0, 1)), z = data.z0 + height * 0.3;
			var r = Math.max(span, height) * 0.55, g = ctx.createRadialGradient(x, z, 0, x, z, r);
			g.addColorStop(0, 'rgba(200,24,20,' + 0.18 * k * pulse + ')');
			g.addColorStop(1, 'rgba(200,24,20,0)');
			ctx.fillStyle = g;
			ctx.fillRect(data.x0, data.z0, span, height);
		},

		meteor_shower: function(ctx, e, t, st, dt) {
			var k = clamp(e.strength, 0, 1);
			if (Math.random() < 5 * k * dt)
				meteors.push({ x: Math.random() * view.w * 1.2, y: Math.random() * view.h * 0.8 - view.h * 0.1, age: 0,
					life: 0.5 + Math.random() * 0.5, len: 90 + Math.random() * 90 });
			screenSpace(ctx);
			for (var i = meteors.length - 1; i >= 0; i--) {
				var m = meteors[i];
				m.age += dt;
				if (m.age > m.life) { meteors.splice(i, 1); continue; }
				var f = m.age / m.life, hx = m.x - f * m.len * 1.6, hy = m.y + f * m.len * 0.9;
				var tx = hx + m.len * 0.85, ty = hy - m.len * 0.48, fade = Math.sin(f * Math.PI);
				var g = ctx.createLinearGradient(tx, ty, hx, hy);
				g.addColorStop(0, 'rgba(255,240,200,0)');
				g.addColorStop(1, 'rgba(255,250,235,' + 0.9 * fade + ')');
				ctx.strokeStyle = g;
				ctx.lineWidth = 1.6;
				ctx.beginPath();
				ctx.moveTo(tx, ty);
				ctx.lineTo(hx, hy);
				ctx.stroke();
				ctx.fillStyle = 'rgba(255,255,255,' + fade + ')';
				ctx.beginPath();
				ctx.arc(hx, hy, 1.8, 0, Math.PI * 2);
				ctx.fill();
			}
		},

		worldevent: function(ctx, e, t, st, dt) {
			var b = e.box, x0 = Math.min(b[0], b[2]), z0 = Math.min(b[1], b[3]), x1 = Math.max(b[0], b[2]), z1 = Math.max(b[1], b[3]);
			var pulse = 0.5 + 0.5 * Math.sin(t * 1.6);
			ctx.fillStyle = 'rgba(150,60,210,' + (0.1 + 0.08 * pulse) + ')';
			ctx.fillRect(x0, z0, x1 - x0, z1 - z0);
			var spores = list(st, 'spores');
			while (spores.length < 60)
				spores.push({ x: x0 + Math.random() * (x1 - x0), z: z0 + Math.random() * (z1 - z0), age: 0, life: 2 + Math.random() * 3,
					drift: (Math.random() - 0.5) * 0.4 });
			for (var i = spores.length - 1; i >= 0; i--) {
				var p = spores[i];
				p.age += dt;
				if (p.age > p.life) { spores.splice(i, 1); continue; }
				p.x += p.drift * (x1 - x0) * 0.02 * dt;
				p.z -= (z1 - z0) * 0.015 * dt;
				glow(ctx, p.x, p.z, px(5), '220,140,255', 0.7 * Math.sin(Math.PI * p.age / p.life));
			}
		},

		generic: function(ctx, e, t) {
			if (e.x === undefined) return;
			var f = (t * 0.4) % 1;
			ctx.strokeStyle = 'rgba(255,200,120,' + (1 - f) * 0.8 + ')';
			ctx.lineWidth = px(2);
			ctx.beginPath();
			ctx.arc(e.x, e.z, (e.r || px(40)) * f, 0, Math.PI * 2);
			ctx.stroke();
		}
	};

	function drawEvents(ctx, t, dt) {
		clear(ctx);
		if (!data || !view) return;
		var seen = {}, showers = false;
		for (var i = 0; i < data.events.length; i++) {
			var e = data.events[i], id = eventId(e);
			seen[id] = true;
			if (e.key === 'meteor_shower') showers = true;
			if (e.x !== undefined && e.r && !screenBox(e.x - e.r * 1.3, e.z - e.r * 1.3, e.x + e.r * 1.3, e.z + e.r * 1.3).visible) continue;
			var key = String(e.key).indexOf('worldevent:') === 0 && e.box ? 'worldevent' : e.key;
			var draw = DRAW[key] || DRAW.generic;
			var st = fx[id] || (fx[id] = {});
			ctx.save();
			worldSpace(ctx);
			try { draw(ctx, e, t, st, dt); }
			catch (err) { if (!st.failed) { st.failed = true; console.warn('ucucraftweather', key, err); } }
			ctx.restore();
		}
		for (var old in fx) if (!seen[old]) delete fx[old];
		if (!showers) meteors = [];
	}

	// ---------------------------------------------------------------- layers and loop

	var LayerClass = L.Layer.extend({
		initialize: function(spec) { this.spec = spec; },
		onAdd: function() {
			var s = this.spec;
			s.active = true;
			s.canvas = makeCanvas(s.depth);
			if (s === windField) s.trails = makeCanvas(s.depth + 1);
			refreshStatic(true);
		},
		onRemove: function() {
			var s = this.spec;
			s.active = false;
			if (s.canvas) L.DomUtil.remove(s.canvas);
			if (s.trails) L.DomUtil.remove(s.trails);
			s.canvas = s.trails = null;
			legend.update();
		}
	});

	windField.depth = 1;
	fogLayer.depth = 3;
	cycloneLayer.depth = 4;
	eventLayer.depth = 5;
	var layers = [windField, fogLayer, cycloneLayer, eventLayer];
	var leaflet = {};
	layers.forEach(function(s) { leaflet[s.name] = new LayerClass(s); });

	var moving = false, frame = null, lastFrame = 0;

	/** After a move, a new map or new data: recompute geometry and the static wind colours. */
	function refreshStatic(geometry) {
		view = computeView();
		layers.forEach(function(s) {
			if (!s.active) return;
			if (s.canvas) place(s.canvas);
			if (s.trails) place(s.trails);
			s.last = 0;
		});
		if (windField.active) {
			paintWindField();
			if (geometry || particles.length === 0) resetParticles();
		}
		legend.update();
		start();
	}

	function start() {
		if (!frame && !moving && layers.some(function(s) { return s.active; })) frame = requestAnimationFrame(loop);
	}

	function loop(ms) {
		frame = null;
		if (moving || !view) return;
		var t = ms / 1000, dt = lastFrame ? Math.min(0.1, t - lastFrame) : 1 / 60;
		lastFrame = t;
		if (!document.hidden && data) {
			if (windField.active && windField.trails) {
				stepParticles(dt);
				drawParticles(windField.trails.getContext('2d'));
			}
			[fogLayer, cycloneLayer, eventLayer].forEach(function(s) {
				if (!s.active || !s.canvas || t - (s.last || 0) < 1 / s.fps) return;
				var since = s.last ? t - s.last : 1 / s.fps;
				s.last = t;
				var ctx = s.canvas.getContext('2d');
				if (s === fogLayer) drawFog(ctx, t);
				else if (s === cycloneLayer) drawCyclones(ctx, t);
				else drawEvents(ctx, t, Math.min(0.2, since));
			});
		}
		if (layers.some(function(s) { return s.active; })) frame = requestAnimationFrame(loop);
	}

	// ---------------------------------------------------------------- legend and readout

	var Legend = L.Control.extend({
		options: { position: 'bottomleft' },
		onAdd: function() {
			var div = L.DomUtil.create('div', 'ucucraft-weather-legend');
			div.style.cssText = 'background:rgba(18,20,26,0.8);color:#fff;font:12px/1.4 sans-serif;'
				+ 'padding:7px 9px;border-radius:7px;min-width:260px;max-width:420px;display:none;pointer-events:none;'
				+ 'box-shadow:0 2px 8px rgba(0,0,0,0.35)';
			var stops = [];
			for (var i = 0; i < STOPS.length; i++)
				stops.push('rgb(' + STOPS[i][1].join(',') + ') ' + (STOPS[i][0] / LUT_MAX * 100).toFixed(1) + '%');
			var ticks = [0, 25, 50, 75, 100, 150, 200].map(function(v) {
				return '<span style="position:absolute;left:' + (v / 100 / LUT_MAX * 100) + '%;transform:translateX(-50%)">' + v + '</span>';
			}).join('');
			div.innerHTML = '<div class="uw-here" style="min-height:16px"></div>'
				+ '<div class="uw-wind" style="display:none;margin-top:5px"><div style="display:flex;align-items:center;gap:7px">'
				+ '<span style="opacity:0.85">Wind %</span><div style="flex:1">'
				+ '<div style="height:8px;border-radius:4px;background:linear-gradient(to right,' + stops.join(',') + ')"></div>'
				+ '<div style="position:relative;height:13px;font-size:10px;opacity:0.8">' + ticks + '</div></div></div></div>'
				+ '<div class="uw-fog" style="display:none;margin-top:3px;opacity:0.85;font-size:11px"></div>';
			this.here = div.querySelector('.uw-here');
			this.wind = div.querySelector('.uw-wind');
			this.fog = div.querySelector('.uw-fog');
			this.div = div;
			return div;
		},
		update: function() {
			if (!this.div) return;
			var any = layers.some(function(s) { return s.active; });
			if (!any) this.here.textContent = '';
			// Cyclones and events alone have no scale to show, so the box appears only with a readout.
			var show = data && (windField.active || fogLayer.active || this.here.textContent);
			this.div.style.display = show ? 'block' : 'none';
			this.wind.style.display = windField.active ? 'block' : 'none';
			this.fog.style.display = fogLayer.active && data ? 'block' : 'none';
			if (data) this.fog.textContent = 'Fog clouds where fog is at least ' + Math.round(data.fogThreshold * 100) + '%';
		}
	});
	var legend = new Legend();
	map.addControl(legend);

	function duration(seconds) {
		seconds = Math.max(0, Math.round(seconds));
		return seconds >= 60 ? Math.floor(seconds / 60) + 'm ' + (seconds % 60) + 's' : seconds + 's';
	}

	map.on('mousemove', function(e) {
		if (!legend.here || !data || !view || !layers.some(function(s) { return s.active; })) return;
		var pos = toWorld(e.containerPoint.x, e.containerPoint.y, [0, 0]), x = pos[0], z = pos[1], s = [0, 0, 0, 0, 0, 0, 0];
		var parts = [];
		if (sample(x, z, s)) {
			var speed = Math.sqrt(s[0] * s[0] + s[1] * s[1]);
			parts.push('Wind ' + Math.round(speed * 100) + '% toward ' + compass(s[0], s[1]) + (speed >= (data.windy || 0.65) ? ', windy' : ''));
			if (s[2] >= 0.05) parts.push('fog ' + Math.round(s[2] * 100) + '% (' + String(data.kinds[s[3]] ? data.kinds[s[3]][0] : 'mist').replace(/_/g, ' ') + ')');
		}
		data.cyclones.forEach(function(c) {
			var p = cyclonePos(c), d = Math.hypot(x - p[0], z - p[1]);
			if (d < c.r) parts.push(cycloneLabel(c) + ', moving ' + compass(c.vx, c.vz)
				+ ', eye ' + Math.round(d) + ' blocks away');
		});
		data.events.forEach(function(ev) {
			var inside = ev.box ? x >= Math.min(ev.box[0], ev.box[2]) && x <= Math.max(ev.box[0], ev.box[2])
					&& z >= Math.min(ev.box[1], ev.box[3]) && z <= Math.max(ev.box[1], ev.box[3])
				: ev.x !== undefined ? Math.hypot(x - ev.x, z - ev.z) <= ev.r
				: !ev.bands || ev.bands.some(function(b) { return z >= b[0] && z <= b[1]; });
			if (inside) parts.push(ev.label || (title(ev.key) + (ev.duration ? ', ' + duration(ev.duration - ageOf(ev)) + ' left' : '')));
		});
		legend.here.textContent = parts.join(' · ');
		legend.update();
	});

	map.on('movestart zoomstart', function() {
		moving = true;
		if (frame) cancelAnimationFrame(frame);
		frame = null;
	});
	map.on('moveend zoomend resize viewreset', function() { moving = false; lastFrame = 0; refreshStatic(true); });
	$(dynmap).bind('mapchanged', function() { refreshStatic(true); });
	$(dynmap).bind('worldchanged', function() { data = null; fx = {}; refreshStatic(true); load(); });

	dynmap.addToLayerSelector(leaflet['Wind'], 'Wind', 20);
	dynmap.addToLayerSelector(leaflet['Fog clouds'], 'Fog clouds', 21);
	dynmap.addToLayerSelector(leaflet['Cyclones'], 'Cyclones', 22);
	dynmap.addToLayerSelector(leaflet['Event effects'], 'Event effects', 23);
	if (flag('show-fog', false)) map.addLayer(leaflet['Fog clouds']);
	if (flag('show-wind', false)) map.addLayer(leaflet['Wind']);
	if (flag('show-cyclones', true)) map.addLayer(leaflet['Cyclones']);
	if (flag('show-events', true)) map.addLayer(leaflet['Event effects']);

	load();
	setInterval(load, refresh);
};
