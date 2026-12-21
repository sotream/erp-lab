import { Route, Routes } from 'react-router';
import Detail from './Detail';
import List from './List';
import Register from './Register';
import './fleet.css';

export default function App() {
  return (
    <Routes>
      <Route index element={<List />} />
      <Route path="new" element={<Register />} />
      <Route path=":id" element={<Detail />} />
    </Routes>
  );
}
