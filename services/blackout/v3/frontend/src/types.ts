export type Row = Record<string, any>;

export type User = {
  id: string;
  email: string;
  display_name: string;
  name?: string;
  must_change_password: boolean;
};

export type Organization = {
  id: string;
  name: string;
  roles: string[];
  all_districts: boolean;
  district_ids: string[];
};

export type CurrentUser = { user: User; organizations: Organization[] };
