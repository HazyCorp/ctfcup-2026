-- Local test account names remain eligible for explicit membership grants.
UPDATE users SET email_verified=false WHERE email_verified AND email LIKE '%@example.test';
