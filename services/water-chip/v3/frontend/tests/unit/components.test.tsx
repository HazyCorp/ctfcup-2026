import { describe, expect, it } from 'vitest';
import { render, screen } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import EntityStatus from '../../src/components/data/EntityStatus';
import ErrorTranscript from '../../src/components/feedback/ErrorTranscript';
import { ApiError } from '../../src/api/client';
import ChipNewPage from '../../src/pages/chips/ChipNewPage';
import { AuthProvider } from '../../src/auth/AuthContext';
import { MemoryRouter } from 'react-router-dom';

describe('EntityStatus', () => {
  it('renders the status text, not only color', () => {
    render(<EntityStatus status="CONTAMINATED" />);
    expect(screen.getByText('CONTAMINATED')).toBeInTheDocument();
  });

  it('renders UNKNOWN for missing status', () => {
    render(<EntityStatus status={null} />);
    expect(screen.getByText('UNKNOWN')).toBeInTheDocument();
  });
});

describe('ErrorTranscript', () => {
  it('shows stable server code and message', () => {
    render(<ErrorTranscript error={new ApiError(409, 'INVALID_CHIP_STATE', 'bad transition')} />);
    expect(screen.getByRole('alert')).toHaveTextContent('[INVALID_CHIP_STATE] bad transition');
  });

  it('renders server text as text, not HTML', () => {
    render(
      <ErrorTranscript
        error={new ApiError(400, 'VALIDATION_ERROR', '<img src=x onerror=alert(1)>')}
      />,
    );
    const alert = screen.getByRole('alert');
    expect(alert.querySelector('img')).toBeNull();
    expect(alert).toHaveTextContent('<img src=x onerror=alert(1)>');
  });
});

describe('ChipNewPage', () => {
  it('requires all fields before submitting', async () => {
    render(
      <MemoryRouter>
        <AuthProvider>
          <ChipNewPage />
        </AuthProvider>
      </MemoryRouter>,
    );
    await userEvent.click(screen.getByRole('button', { name: /register chip/i }));
    expect(await screen.findByText('Settlement is required')).toBeInTheDocument();
    expect(await screen.findByText('Recovery key is required')).toBeInTheDocument();
  });

  it('keeps the submit disabled state away until submission', () => {
    render(
      <MemoryRouter>
        <AuthProvider>
          <ChipNewPage />
        </AuthProvider>
      </MemoryRouter>,
    );
    expect(screen.getByRole('button', { name: /register chip/i })).toBeEnabled();
  });
});
