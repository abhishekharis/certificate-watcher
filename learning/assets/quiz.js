// Reusable quiz: <div class="quiz" data-src="id-of-json-script"></div>. Instant feedback, no scoring server.
document.querySelectorAll('.quiz').forEach(function (root) {
  var items = JSON.parse(document.getElementById(root.dataset.src).textContent);
  items.forEach(function (item, i) {
    var box = document.createElement('div'); box.className = 'q';
    var p = document.createElement('p'); p.textContent = (i + 1) + '. ' + item.q; box.appendChild(p);
    var fb = document.createElement('div'); fb.className = 'fb';
    item.options.forEach(function (text, j) {
      var b = document.createElement('button'); b.textContent = text;
      b.onclick = function () {
        box.querySelectorAll('button').forEach(function (x) { x.disabled = true; });
        var ok = j === item.answer;
        b.classList.add(ok ? 'right' : 'wrong');
        if (!ok) box.querySelectorAll('button')[item.answer].classList.add('right');
        fb.textContent = (ok ? 'Correct. ' : 'Not quite. ') + item.why;
      };
      box.appendChild(b);
    });
    box.appendChild(fb); root.appendChild(box);
  });
});
