import { defineConfig } from 'vitest/config';

// Unit tests for the framework-free code (utils): `npm test`. Specs sit next to the file they test.
export default defineConfig({
  test: {
    include: ['src/**/*.spec.ts'],
    environment: 'node',
  },
});
