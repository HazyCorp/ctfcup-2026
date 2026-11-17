export type Row = Record<string, any>;

export type Access = { can: (role: string) => boolean; userId: string };

export type Directory = {
  districts: Row[];
  members: Row[];
  crews: Row[];
  vehicles: Row[];
  materials: Row[];
  warehouses: Row[];
  assets: Row[];
  incidents: Row[];
};
