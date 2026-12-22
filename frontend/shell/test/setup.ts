import { cleanup } from '@testing-library/react';
import { afterEach } from 'vitest';
import { installSelectPolyfills } from '@erp/ui/testing';

if (typeof Element !== 'undefined') installSelectPolyfills();

afterEach(cleanup);
