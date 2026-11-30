export type Row = Record<string, any>;

export type Access = { can: (role: string) => boolean; userId: string };

export type DirectoryKind = 'districts' | 'members' | 'crews' | 'vehicles'
  | 'materials' | 'warehouses' | 'assets' | 'incidents';

export type Directory = Record<DirectoryKind, Row[]> & {
  pages: Partial<Record<DirectoryKind, {
    error: unknown; pending: boolean; next?: () => void; retry: () => void;
  }>>;
};
