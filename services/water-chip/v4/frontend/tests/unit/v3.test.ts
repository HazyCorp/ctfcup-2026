import { describe, expect, it } from 'vitest';
import { profileSchema } from '../../src/pages/calibration/CalibrationProfileNewPage';
import { describeBytes, fileToBase64, MAX_CLASS_FILE_BYTES } from '../../src/api/base64';

describe('calibration profile schema', () => {
  it('accepts a valid profile', () => {
    expect(
      profileSchema.safeParse({ name: 'emergency-purge', className: 'PurgeProfile' }).success,
    ).toBe(true);
  });

  it('accepts packaged binary names', () => {
    expect(
      profileSchema.safeParse({ name: 'p', className: 'example.water.PurgeProfile' }).success,
    ).toBe(true);
  });

  it('rejects class names with illegal characters', () => {
    expect(profileSchema.safeParse({ name: 'p', className: 'Purge Profile' }).success).toBe(false);
    expect(profileSchema.safeParse({ name: 'p', className: 'Purge/Profile' }).success).toBe(false);
    expect(profileSchema.safeParse({ name: 'p', className: '[LPurge;' }).success).toBe(false);
  });

  it('limits name length', () => {
    expect(
      profileSchema.safeParse({ name: 'x'.repeat(81), className: 'PurgeProfile' }).success,
    ).toBe(false);
  });
});

describe('class file handling', () => {
  it('encodes file bytes as Base64 without data URL prefix', async () => {
    const bytes = new Uint8Array([0xca, 0xfe, 0xba, 0xbe, 0x00, 0x00, 0x00, 0x3d]);
    const file = new File([bytes], 'PurgeProfile.class', { type: 'application/octet-stream' });
    const base64 = await fileToBase64(file);
    expect(base64).not.toContain('data:');
    expect(base64).not.toContain(',');
    expect(atob(base64)).toBe(String.fromCharCode(...bytes));
  });

  it('treats 64 KiB as the maximum class size', () => {
    expect(MAX_CLASS_FILE_BYTES).toBe(65536);
    expect(describeBytes(512)).toBe('512 B');
    expect(describeBytes(65536)).toBe('64.0 KiB');
  });
});
