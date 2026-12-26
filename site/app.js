(function () {
  'use strict';

  // Переключение светлой и тёмной темы страницы
  var root = document.documentElement;
  var toggle = document.getElementById('theme-toggle');

  if (toggle) {
    toggle.addEventListener('click', function () {
      var dark = root.dataset.theme === 'dark';
      if (dark) {
        delete root.dataset.theme;
      } else {
        root.dataset.theme = 'dark';
      }
      try {
        localStorage.setItem('datebook-theme', dark ? 'light' : 'dark');
      } catch (e) {}
    });
  }

  // Галерея экранов
  var stage = document.getElementById('show-stage');
  if (!stage) return;

  var slides = Array.prototype.slice.call(stage.querySelectorAll('.slide'));
  var strip = document.querySelector('.show-thumbs');
  var thumbs = Array.prototype.slice.call(document.querySelectorAll('.thumb[data-target]'));
  var arrows = Array.prototype.slice.call(stage.querySelectorAll('[data-step]'));
  var current = 0;

  function show(index, scrollThumb) {
    if (!slides.length) return;
    current = ((index % slides.length) + slides.length) % slides.length;

    slides.forEach(function (slide, i) {
      var active = i === current;
      slide.hidden = !active;
      slide.classList.toggle('is-active', active);
    });

    var id = slides[current].getAttribute('data-slide');
    var activeThumb = null;

    thumbs.forEach(function (thumb) {
      var active = thumb.getAttribute('data-target') === id;
      thumb.classList.toggle('is-active', active);
      thumb.setAttribute('aria-selected', active ? 'true' : 'false');
      thumb.tabIndex = active ? 0 : -1;
      if (active) activeThumb = thumb;
    });

    if (activeThumb && scrollThumb && strip) {
      var targetLeft = activeThumb.offsetLeft - (strip.clientWidth - activeThumb.offsetWidth) / 2;
      try {
        strip.scrollTo({ left: targetLeft, behavior: 'smooth' });
      } catch (e) {
        strip.scrollLeft = targetLeft;
      }
    }

    var tint = slides[current].getAttribute('data-tint');
    if (tint) stage.style.setProperty('--stage-tint', tint);
  }

  thumbs.forEach(function (thumb, i) {
    thumb.addEventListener('click', function () {
      var id = thumb.getAttribute('data-target');
      var index = 0;
      slides.forEach(function (slide, j) {
        if (slide.getAttribute('data-slide') === id) index = j;
      });
      show(index, false);
    });

    thumb.addEventListener('keydown', function (event) {
      var dir = event.key === 'ArrowRight' ? 1 : event.key === 'ArrowLeft' ? -1 : 0;
      if (!dir) return;
      event.preventDefault();
      var next = thumbs[(i + dir + thumbs.length) % thumbs.length];
      next.focus();
      next.click();
    });
  });

  arrows.forEach(function (button) {
    button.addEventListener('click', function () {
      var step = parseInt(button.getAttribute('data-step'), 10) || 1;
      show(current + step, true);
    });
  });

  // Свайп на телефоне
  var touchX = null;
  var touchY = null;

  stage.addEventListener('touchstart', function (event) {
    if (event.touches.length !== 1) return;
    touchX = event.touches[0].clientX;
    touchY = event.touches[0].clientY;
  }, { passive: true });

  stage.addEventListener('touchend', function (event) {
    if (touchX === null || !event.changedTouches.length) return;
    var dx = event.changedTouches[0].clientX - touchX;
    var dy = event.changedTouches[0].clientY - touchY;
    touchX = null;
    touchY = null;
    if (Math.abs(dx) > 50 && Math.abs(dx) > Math.abs(dy) * 1.5) {
      show(current + (dx < 0 ? 1 : -1), true);
    }
  }, { passive: true });

  show(0, false);
})();
