import { cleanup } from '@testing-library/react';
import { afterEach } from 'vitest';
import { installSelectPolyfills } from '../src/testing.ts';

installSelectPolyfills();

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

afterEach(cleanup);
