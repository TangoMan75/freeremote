(function () {
  'use strict';

  var reduceMotion = window.matchMedia && window.matchMedia('(prefers-reduced-motion: reduce)').matches;

  /* Mobile navigation */
  var mobileMenu = document.querySelector('.mobile-menu');
  if (mobileMenu) {
    var menuSummary = mobileMenu.querySelector('summary');

    mobileMenu.querySelectorAll('a').forEach(function (link) {
      link.addEventListener('click', function () {
        mobileMenu.open = false;
      });
    });

    document.addEventListener('click', function (event) {
      if (mobileMenu.open && !mobileMenu.contains(event.target)) {
        mobileMenu.open = false;
      }
    });

    document.addEventListener('keydown', function (event) {
      if (event.key === 'Escape' && mobileMenu.open) {
        mobileMenu.open = false;
        if (menuSummary) menuSummary.focus();
      }
    });

    window.addEventListener('resize', function () {
      if (window.innerWidth > 980) mobileMenu.open = false;
    });
  }

  /* Header shadow after scrolling */
  var header = document.querySelector('.site-header');
  if (header) {
    var updateHeader = function () {
      header.classList.toggle('is-scrolled', window.scrollY > 8);
    };
    updateHeader();
    window.addEventListener('scroll', updateHeader, { passive: true });
  }

  /* Copy-to-clipboard buttons */
  var copyStatus = document.getElementById('copy-status');

  function legacyCopy(text) {
    var area = document.createElement('textarea');
    area.value = text;
    area.setAttribute('readonly', '');
    area.style.position = 'fixed';
    area.style.top = '-1000px';
    area.style.opacity = '0';
    document.body.appendChild(area);
    area.select();
    var copied = false;
    try {
      copied = document.execCommand('copy');
    } catch (error) {
      copied = false;
    }
    document.body.removeChild(area);
    return copied;
  }

  function copyText(text) {
    if (navigator.clipboard && window.isSecureContext) {
      return navigator.clipboard.writeText(text).catch(function () {
        return legacyCopy(text) ? undefined : Promise.reject(new Error('copy failed'));
      });
    }
    return legacyCopy(text) ? Promise.resolve() : Promise.reject(new Error('copy failed'));
  }

  document.querySelectorAll('[data-copy-target]').forEach(function (button) {
    var targetSelector = button.getAttribute('data-copy-target');
    var target = targetSelector ? document.querySelector(targetSelector) : null;
    var label = button.querySelector('span');

    if (!target || !label) return;

    button.addEventListener('click', function () {
      var text = target.textContent.replace(/\s+$/, '');
      copyText(text).then(function () {
        button.classList.add('is-copied');
        label.textContent = 'Copied';
        if (copyStatus) copyStatus.textContent = 'Commands copied to clipboard.';
        window.setTimeout(function () {
          button.classList.remove('is-copied');
          label.textContent = 'Copy';
        }, 2200);
      }).catch(function () {
        if (copyStatus) copyStatus.textContent = 'Copy failed. Select the commands manually.';
      });
    });
  });

  /* Screenshot lightbox */
  var lightbox = document.getElementById('lightbox');
  var lightboxImage = document.getElementById('lightbox-image');
  var lightboxTitle = document.getElementById('lightbox-title');
  var closeButton = lightbox ? lightbox.querySelector('.lightbox-close') : null;
  var lastTrigger = null;

  function closeLightbox() {
    if (!lightbox) return;
    if (typeof lightbox.close === 'function' && lightbox.open) {
      lightbox.close();
    } else {
      lightbox.removeAttribute('open');
      document.body.classList.remove('lightbox-open');
      if (lastTrigger) lastTrigger.focus();
    }
  }

  if (lightbox && lightboxImage && lightboxTitle && closeButton) {
    document.querySelectorAll('[data-lightbox]').forEach(function (trigger) {
      trigger.addEventListener('click', function (event) {
        event.preventDefault();
        var source = trigger.getAttribute('href');
        var innerImage = trigger.querySelector('img');
        lastTrigger = trigger;

        lightboxImage.src = source;
        lightboxImage.alt = innerImage ? innerImage.alt : '';
        lightboxTitle.textContent = trigger.getAttribute('data-title') || 'Screenshot';
        document.body.classList.add('lightbox-open');

        if (typeof lightbox.showModal === 'function') {
          if (!lightbox.open) lightbox.showModal();
        } else {
          lightbox.setAttribute('open', '');
        }

        window.requestAnimationFrame(function () {
          closeButton.focus();
        });
      });
    });

    closeButton.addEventListener('click', closeLightbox);

    lightbox.addEventListener('click', function (event) {
      if (event.target === lightbox) {
        var rect = lightbox.getBoundingClientRect();
        var outside = event.clientX < rect.left || event.clientX > rect.right ||
          event.clientY < rect.top || event.clientY > rect.bottom;
        if (outside) closeLightbox();
      }
    });

    lightbox.addEventListener('close', function () {
      document.body.classList.remove('lightbox-open');
      lightboxImage.removeAttribute('src');
      if (lastTrigger) lastTrigger.focus();
    });
  }

  /* Reveal on scroll, with a no-observer fallback */
  var revealItems = Array.prototype.slice.call(document.querySelectorAll('.reveal'));

  if (!revealItems.length) return;

  if (!('IntersectionObserver' in window) || reduceMotion) {
    revealItems.forEach(function (item) {
      item.classList.add('is-visible');
    });
    return;
  }

  var observer = new IntersectionObserver(function (entries) {
    entries.forEach(function (entry) {
      if (entry.isIntersecting) {
        entry.target.classList.add('is-visible');
        observer.unobserve(entry.target);
      }
    });
  }, {
    rootMargin: '0px 0px -8% 0px',
    threshold: 0.08
  });

  revealItems.forEach(function (item) {
    observer.observe(item);
  });

  var revealCheckPending = false;

  function revealPassedItems() {
    if (revealCheckPending) return;
    revealCheckPending = true;
    window.requestAnimationFrame(function () {
      revealCheckPending = false;
      var limit = window.innerHeight * 1.05;
      revealItems.forEach(function (item) {
        if (item.classList.contains('is-visible')) return;
        if (item.getBoundingClientRect().top < limit) {
          item.classList.add('is-visible');
          observer.unobserve(item);
        }
      });
    });
  }

  window.addEventListener('scroll', revealPassedItems, { passive: true });
  revealPassedItems();

  window.setTimeout(function () {
    revealItems.forEach(function (item) {
      if (item.classList.contains('is-visible')) return;
      var rect = item.getBoundingClientRect();
      if (rect.top < window.innerHeight * 1.05) {
        item.classList.add('is-visible');
        observer.unobserve(item);
      }
    });
  }, 1200);
})();
