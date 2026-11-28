// Reusable flow diagram. <div class="diagram" data-src="json-script-id"></div>
// Spec: {"nodes":[{"id","col","row","title","sub":"line1|line2","kind":"hot|ext|store|(none)"}],
//        "edges":[["fromId","toId","optional label"]]}
(function () {
  var W = 164, H = 64, GX = 46, GY = 38, P = 8, NS = 'http://www.w3.org/2000/svg', uid = 0;
  function el(n, a, p) { var e = document.createElementNS(NS, n); for (var k in a) e.setAttribute(k, a[k]); if (p) p.appendChild(e); return e; }
  document.querySelectorAll('.diagram').forEach(function (root) {
    var spec = JSON.parse(document.getElementById(root.dataset.src).textContent), id = 'm' + (uid++), by = {}, mc = 0, mr = 0;
    spec.nodes.forEach(function (n) { by[n.id] = n; mc = Math.max(mc, n.col); mr = Math.max(mr, n.row); n.x = P + n.col * (W + GX); n.y = P + n.row * (H + GY); });
    var w = P * 2 + (mc + 1) * W + mc * GX + 6, h = P * 2 + (mr + 1) * H + mr * GY;
    var svg = el('svg', { viewBox: '0 0 ' + w + ' ' + h, role: 'img' }, root);
    var d = el('defs', {}, svg), m = el('marker', { id: id, viewBox: '0 0 10 10', refX: 9, refY: 5, markerWidth: 7, markerHeight: 7, orient: 'auto' }, d);
    el('path', { d: 'M0 0L10 5L0 10z', 'class': 'arr' }, m);
    (spec.edges || []).forEach(function (ed) {
      var a = by[ed[0]], b = by[ed[1]], path, lx, ly;
      if (a.row === b.row) {
        var fwd = b.col > a.col, x1 = fwd ? a.x + W : a.x, x2 = fwd ? b.x : b.x + W, y = a.y + H / 2;
        path = 'M' + x1 + ' ' + y + 'H' + (x2 + (fwd ? -2 : 2)); lx = (x1 + x2) / 2; ly = y - 7;
      } else if (a.col === b.col) {
        var dn = b.row > a.row, y1 = dn ? a.y + H : a.y, y2 = dn ? b.y : b.y + H, x = a.x + W / 2;
        path = 'M' + x + ' ' + y1 + 'V' + (y2 + (dn ? -2 : 2)); lx = x + 4; ly = (y1 + y2) / 2 + 4;
      } else {
        var fw = b.col > a.col, xa = fw ? a.x + W : a.x, xb = fw ? b.x : b.x + W, ya = a.y + H / 2, yb = b.y + H / 2, xm = (xa + xb) / 2;
        path = 'M' + xa + ' ' + ya + 'H' + xm + 'V' + yb + 'H' + (xb + (fw ? -2 : 2)); lx = xm; ly = (ya + yb) / 2 - 6;
      }
      el('path', { d: path, 'class': 'e', 'marker-end': 'url(#' + id + ')' }, svg);
      if (ed[2]) { var t = el('text', { x: lx, y: ly, 'class': 'l' }, svg); t.textContent = ed[2]; }
    });
    spec.nodes.forEach(function (n) {
      var g = el('g', { 'class': 'node ' + (n.kind || '') }, svg);
      el('rect', { x: n.x, y: n.y, width: W, height: H, rx: 8 }, g);
      var lines = (n.sub || '').split('|'), y0 = n.y + (lines[0] ? 25 : 38);
      var t = el('text', { x: n.x + W / 2, y: y0, 'class': 't' }, g); t.textContent = n.title;
      lines.forEach(function (ln, i) { if (!ln) return; var s = el('text', { x: n.x + W / 2, y: y0 + 16 + i * 13, 'class': 's' }, g); s.textContent = ln; });
    });
  });
})();
