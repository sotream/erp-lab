import { cleanup } from '@testing-library/react';
import { afterEach, vi } from 'vitest';
import { clearListCache } from '../src/list-cache.ts';
import { installSelectPolyfills } from '@erp/ui/testing';

// jsdom has no modal <dialog> support; mimic open/close so role `dialog` becomes accessible.
if (!HTMLDialogElement.prototype.showModal) {
  HTMLDialogElement.prototype.showModal = function showModal(this: HTMLDialogElement) {
    this.setAttribute('open', '');
  };
  HTMLDialogElement.prototype.close = function close(this: HTMLDialogElement) {
    this.removeAttribute('open');
    this.dispatchEvent(new Event('close'));
  };
}

installSelectPolyfills();

afterEach(() => {
  cleanup();
  vi.restoreAllMocks();
  clearListCache();
});
