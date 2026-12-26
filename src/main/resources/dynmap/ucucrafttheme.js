/*
 * UCUCraft map theme for Dynmap: a winter look for the whole page.
 *   - a UCUCraft title badge with a snowfall switch
 *   - frosted, ice-blue panels for the zoom, layer, coordinate, clock and sidebar controls
 *   - a night-blue backdrop where the map has no tiles yet
 *   - light snowfall over the map (off for visitors who ask for reduced motion)
 * Installed by the UcucraftWeather plugin into Dynmap's web/js folder. Enable it with
 *   - class: org.dynmap.ClientComponent
 *     type: ucucrafttheme
 * under components in plugins/dynmap/configuration.txt. Optional keys: title (UCUCraft),
 * subtitle (Sundered Sea), snow (true: snowfall on unless the visitor turned it off).
 */
componentconstructors['ucucrafttheme'] = function(dynmap, configuration) {
	var title = configuration.title || 'UCUCraft';
	var subtitle = configuration.subtitle || 'Sundered Sea';
	var snowDefault = configuration.snow === undefined ? true : (configuration.snow === true || configuration.snow === 'true');
	var reduced = window.matchMedia && window.matchMedia('(prefers-reduced-motion: reduce)').matches;
	var STORE = 'ucucraft.snow';

	var SNOWFLAKE = '<svg viewBox="0 0 24 24" aria-hidden="true" fill="none" stroke="currentColor" stroke-width="1.6" stroke-linecap="round">'
		+ '<path d="M12 2v20M3.3 7l17.4 10M3.3 17l17.4-10"/>'
		+ '<path d="M9.5 3.5 12 6l2.5-2.5M9.5 20.5 12 18l2.5 2.5M3.6 10.4l3.4-.9-.9-3.4M20.4 13.6l-3.4.9.9 3.4M6.1 17.9l.9-3.4-3.4-.9M17.9 6.1l-.9 3.4 3.4.9"/></svg>';
	var LAYERS = 'data:image/svg+xml,' + encodeURIComponent('<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 24 24" fill="none" '
		+ 'stroke="#dcefff" stroke-width="1.6" stroke-linejoin="round"><path d="m12 3 9 5-9 5-9-5z"/><path d="m3 12 9 5 9-5"/><path d="m3 16 9 5 9-5"/></svg>');

	var css = [
		':root{--uc-ice:#dcefff;--uc-text:#eef7ff;--uc-dim:#a9c4dc;--uc-accent:#8fd3ff;--uc-glass:rgba(13,27,46,.74);',
		'--uc-glass-hi:rgba(26,48,76,.82);--uc-line:rgba(170,215,255,.26);--uc-shadow:0 6px 22px rgba(2,8,18,.45)}',
		'.dynmap,.dynmap .leaflet-container{font-family:"Inter","Segoe UI",system-ui,-apple-system,sans-serif}',
		// Dynmap sets each map's background inline (black), so this needs !important.
		'.dynmap>.map,.dynmap .map.leaflet-container{background:radial-gradient(ellipse at 50% 30%,#1b3657 0%,#0e1f35 52%,#060d19 100%)!important}',
		// Leaflet controls
		'.dynmap .leaflet-bar,.dynmap .leaflet-control-layers,.dynmap .coord-control{background:var(--uc-glass);',
		'-webkit-backdrop-filter:blur(10px);backdrop-filter:blur(10px);border:1px solid var(--uc-line)!important;',
		'border-radius:12px!important;box-shadow:var(--uc-shadow);color:var(--uc-text)}',
		'.dynmap .leaflet-bar a,.dynmap .leaflet-bar a:hover{background:transparent;color:var(--uc-ice);border-bottom:1px solid var(--uc-line);',
		'width:32px;height:32px;line-height:32px;font-weight:400}',
		'.dynmap .leaflet-bar a:last-child{border-bottom:none}',
		'.dynmap .leaflet-bar a:hover{background:rgba(143,211,255,.16);color:#fff}',
		'.dynmap .leaflet-bar a.leaflet-disabled{color:rgba(220,239,255,.3);background:transparent}',
		'.dynmap .leaflet-control-layers:hover{background:var(--uc-glass-hi)}',
		'.dynmap .leaflet-control-layers-toggle{background-image:url("' + LAYERS + '");background-size:22px 22px;width:36px;height:36px}',
		'.dynmap .leaflet-control-layers-expanded{padding:8px 12px 8px 8px;color:var(--uc-text);font-size:13px}',
		'.dynmap .leaflet-control-layers-expanded label{padding:3px 2px;cursor:pointer}',
		'.dynmap .leaflet-control-layers-expanded label:hover{color:#fff}',
		'.dynmap .leaflet-control-layers-selector{accent-color:#8fd3ff;margin-right:6px}',
		'.dynmap .leaflet-control-layers-separator{border-top-color:var(--uc-line)}',
		'.dynmap .coord-control{padding:6px 10px;min-width:96px;font-size:12px}',
		'.dynmap .coord-control .coord-control-label{color:var(--uc-dim);text-transform:none}',
		'.dynmap .coord-control .coord-control-value{color:#fff;font-weight:600;font-variant-numeric:tabular-nums}',
		'.dynmap .dynmap-link{background:var(--uc-glass);border:1px solid var(--uc-line)}',
		// Title badge
		'.uc-brand{display:flex;align-items:center;gap:10px;padding:8px 10px 8px 9px;background:var(--uc-glass);',
		'-webkit-backdrop-filter:blur(10px);backdrop-filter:blur(10px);border:1px solid var(--uc-line);border-radius:14px;',
		'box-shadow:var(--uc-shadow);color:var(--uc-text);pointer-events:auto;user-select:none}',
		'.uc-brand .uc-mark{width:30px;height:30px;border-radius:9px;display:grid;place-items:center;color:#e9f6ff;',
		'background:linear-gradient(150deg,#5fb6ee 0%,#2b6fa8 60%,#1c4a78 100%);box-shadow:inset 0 1px 0 rgba(255,255,255,.35)}',
		'.uc-brand .uc-mark svg{width:20px;height:20px}',
		'.uc-brand .uc-name{font-size:16px;font-weight:700;letter-spacing:.01em;line-height:1.1}',
		'.uc-brand .uc-sub{font-size:11.5px;color:var(--uc-dim);line-height:1.3}',
		'.uc-brand .uc-snow{margin-left:4px;border:1px solid var(--uc-line);background:rgba(143,211,255,.1);color:var(--uc-ice);',
		'border-radius:8px;height:28px;padding:0 9px;font:inherit;font-size:12px;cursor:pointer;display:flex;align-items:center;gap:5px}',
		'.uc-brand .uc-snow svg{width:14px;height:14px}',
		'.uc-brand .uc-snow[aria-pressed="false"]{opacity:.6}',
		'.uc-brand .uc-snow:hover{background:rgba(143,211,255,.22);color:#fff}',
		'.uc-brand .uc-snow:focus-visible{outline:2px solid var(--uc-accent);outline-offset:2px}',
		// Clock
		'.dynmap .largeclock{background:var(--uc-glass);-webkit-backdrop-filter:blur(10px);backdrop-filter:blur(10px);',
		'border:1px solid var(--uc-line);border-top:none;border-radius:0 0 14px 14px;box-shadow:var(--uc-shadow)}',
		'.dynmap .digitalclock{color:var(--uc-text);font-weight:600;font-variant-numeric:tabular-nums}',
		// Sidebar
		'.dynmap .sidebar{background:rgba(11,23,40,.86);-webkit-backdrop-filter:blur(12px);backdrop-filter:blur(12px);',
		'border-left:1px solid var(--uc-line);color:var(--uc-text)}',
		'.dynmap .hitbar{background-color:rgba(11,23,40,.86);border:1px solid var(--uc-line);border-radius:10px 0 0 10px}',
		'.dynmap legend{color:var(--uc-ice);font-size:12px;letter-spacing:.04em;text-transform:uppercase;font-weight:600}',
		'.dynmap fieldset{border-top:1px solid var(--uc-line)}',
		'.dynmap .panel .subsection{border-bottom:1px solid var(--uc-line);color:var(--uc-text)}',
		'.dynmap .sublist .item{background:rgba(143,211,255,.08);border:1px solid var(--uc-line);border-radius:7px}',
		'.dynmap .sublist .item:hover{background:rgba(143,211,255,.18);border-color:rgba(170,215,255,.5)}',
		'.dynmap .sublist .item.selected{background:rgba(143,211,255,.3);border-color:var(--uc-accent)}',
		'.dynmap .playerlist .player{border-radius:8px}',
		'.dynmap .playerlist .player:hover{background:rgba(143,211,255,.12)}',
		'.dynmap .playerlist .player.following{border-color:var(--uc-accent)}',
		// Player and marker labels, popups
		'.dynmap .playerName,.dynmap .playerNameSm,.dynmap .playerNameLg{background:rgba(11,23,40,.8);border:1px solid var(--uc-line);',
		'border-radius:7px;padding:2px 6px;color:#fff;font-size:12px}',
		'.dynmap .mapMarker .markerName{background:rgba(11,23,40,.8);border:1px solid var(--uc-line);border-radius:7px;color:#fff}',
		'.dynmap .leaflet-popup-content-wrapper,.dynmap .leaflet-popup-tip{background:var(--uc-glass-hi);color:var(--uc-text);',
		'-webkit-backdrop-filter:blur(10px);backdrop-filter:blur(10px);border:1px solid var(--uc-line);box-shadow:var(--uc-shadow)}',
		'.dynmap .leaflet-popup-content-wrapper{border-radius:12px}',
		// The weather layers' legend joins the theme
		'.dynmap .ucucraft-weather-legend{background:var(--uc-glass)!important;-webkit-backdrop-filter:blur(10px);backdrop-filter:blur(10px);',
		'border:1px solid var(--uc-line);border-radius:12px!important;box-shadow:var(--uc-shadow)!important;color:var(--uc-text)!important}',
		// Chat
		'.dynmap .messagelist{color:var(--uc-text)}',
		'.dynmap .chatinput{background:var(--uc-glass);color:var(--uc-text);border:1px solid var(--uc-line);border-radius:8px}',
		// Snow sits over the map, under the controls
		'.uc-snowfall{position:absolute;inset:0;pointer-events:none;z-index:450}',
		// A faint frost along the edges of the view
		'.uc-frost{position:absolute;inset:0;pointer-events:none;z-index:449;',
		'box-shadow:inset 0 0 90px rgba(200,230,255,.10),inset 0 0 16px rgba(220,240,255,.08)}'
	].join('');

	var style = document.createElement('style');
	style.id = 'ucucraft-theme';
	style.textContent = css;
	document.head.appendChild(style);

	document.title = title + ' · ' + subtitle + ' map';
	var icon = document.querySelector('link[rel~="icon"]') || document.createElement('link');
	icon.rel = 'icon';
	icon.href = 'data:image/svg+xml,' + encodeURIComponent('<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 32 32">'
		+ '<rect width="32" height="32" rx="8" fill="#2b6fa8"/><g fill="none" stroke="#eaf6ff" stroke-width="2" stroke-linecap="round">'
		+ '<path d="M16 5v22M6.5 10.5l19 11M6.5 21.5l19-11"/></g></svg>');
	document.head.appendChild(icon);

	// ---------------------------------------------------------------- badge

	function snowOn() {
		var saved = null;
		try { saved = localStorage.getItem(STORE); } catch (e) { /* private mode */ }
		if (saved) return saved === 'on';
		return snowDefault && !reduced;
	}

	var badge = document.createElement('div');
	badge.className = 'uc-brand leaflet-control';
	badge.innerHTML = '<div class="uc-mark">' + SNOWFLAKE + '</div>'
		+ '<div><div class="uc-name"></div><div class="uc-sub"></div></div>'
		+ '<button type="button" class="uc-snow" title="Snowfall on the map">' + SNOWFLAKE + '<span>Snow</span></button>';
	badge.querySelector('.uc-name').textContent = title;
	badge.querySelector('.uc-sub').textContent = subtitle;
	// ucucraftweather.js adds the season the world is in.
	badge.querySelector('.uc-sub').dataset.name = subtitle;
	var toggle = badge.querySelector('.uc-snow');
	L.DomEvent.disableClickPropagation(badge);
	L.DomEvent.disableScrollPropagation(badge);
	var corner = dynmap.map.getContainer().querySelector('.leaflet-top.leaflet-left');
	if (corner) corner.insertBefore(badge, corner.firstChild);

	// ---------------------------------------------------------------- snowfall

	var container = dynmap.map.getContainer();
	var frost = document.createElement('div');
	frost.className = 'uc-frost';
	container.appendChild(frost);

	var canvas = document.createElement('canvas');
	canvas.className = 'uc-snowfall';
	container.appendChild(canvas);
	var ctx = canvas.getContext('2d');
	var DPR = Math.min(2, window.devicePixelRatio || 1);
	var flakes = [], running = false, frame = null, last = 0, wind = 0;

	function resize() {
		var w = container.clientWidth, h = container.clientHeight;
		canvas.width = Math.round(w * DPR);
		canvas.height = Math.round(h * DPR);
		var want = Math.min(220, Math.round(w * h / 7000));
		while (flakes.length < want) flakes.push(flake(w, h, true));
		flakes.length = want;
	}

	function flake(w, h, anywhere) {
		var depth = Math.random();                  // 0 far, 1 near
		return {
			x: Math.random() * w, y: anywhere ? Math.random() * h : -10,
			r: 0.6 + depth * depth * 2.4,
			vy: 14 + depth * 46,
			sway: 6 + Math.random() * 18, phase: Math.random() * Math.PI * 2, freq: 0.4 + Math.random() * 0.8,
			a: 0.35 + depth * 0.5
		};
	}

	function draw(ms) {
		frame = null;
		if (!running) return;
		var t = ms / 1000, dt = last ? Math.min(0.1, t - last) : 1 / 30;
		if (dt < 1 / 32) { frame = requestAnimationFrame(draw); return; }  // about 30 fps is enough for snow
		last = t;
		var w = container.clientWidth, h = container.clientHeight;
		wind = 10 * Math.sin(t * 0.07) + 6 * Math.sin(t * 0.23);
		ctx.setTransform(DPR, 0, 0, DPR, 0, 0);
		ctx.clearRect(0, 0, w, h);
		for (var i = 0; i < flakes.length; i++) {
			var f = flakes[i];
			f.y += f.vy * dt;
			f.x += (wind * (0.4 + f.r / 3) + Math.cos(t * f.freq + f.phase) * f.sway) * dt;
			if (f.y > h + 10) flakes[i] = f = flake(w, h, false);
			if (f.x > w + 10) f.x -= w + 20; else if (f.x < -10) f.x += w + 20;
			ctx.globalAlpha = f.a;
			ctx.fillStyle = '#f4faff';
			ctx.beginPath();
			ctx.arc(f.x, f.y, f.r, 0, Math.PI * 2);
			ctx.fill();
		}
		ctx.globalAlpha = 1;
		frame = requestAnimationFrame(draw);
	}

	function setSnow(on, remember) {
		running = on && !document.hidden;
		toggle.setAttribute('aria-pressed', on ? 'true' : 'false');
		canvas.style.display = on ? 'block' : 'none';
		if (remember) { try { localStorage.setItem(STORE, on ? 'on' : 'off'); } catch (e) { /* private mode */ } }
		if (running && !frame) { last = 0; frame = requestAnimationFrame(draw); }
	}

	toggle.addEventListener('click', function() { setSnow(toggle.getAttribute('aria-pressed') !== 'true', true); });
	document.addEventListener('visibilitychange', function() { setSnow(toggle.getAttribute('aria-pressed') === 'true', false); });
	window.addEventListener('resize', resize);
	resize();
	setSnow(snowOn(), false);
};
